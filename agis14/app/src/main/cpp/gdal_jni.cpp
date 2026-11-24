#include <jni.h>
#include <gdal_priv.h>
#include <gdalwarper.h>
#include <ogrsf_frmts.h>
#include <cpl_conv.h>
#include <string>
#include <sstream>
#include <vector>
#include <algorithm>
#include <array>
#include <cmath>

static std::string jstringValue(JNIEnv* env, jstring value) {
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_agis_app_GdalEngine_nativeConfigureDataPaths(JNIEnv* env, jobject,
                                                       jstring jgdalData, jstring jprojData) {
    const std::string gdalData = jstringValue(env, jgdalData);
    const std::string projData = jstringValue(env, jprojData);
    CPLSetConfigOption("GDAL_DATA", gdalData.c_str());
    CPLSetConfigOption("PROJ_DATA", projData.c_str());
    CPLSetConfigOption("PROJ_LIB", projData.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeInspect(JNIEnv* env, jobject, jstring jpath) {
    const std::string path = jstringValue(env, jpath);
    GDALAllRegister();
    CPLErrorReset();
    GDALDataset* ds = static_cast<GDALDataset*>(GDALOpenEx(path.c_str(), GDAL_OF_READONLY | GDAL_OF_VECTOR | GDAL_OF_RASTER | GDAL_OF_VERBOSE_ERROR, nullptr, nullptr, nullptr));
    if (!ds) {
        std::ostringstream error;
        error << "GDAL could not open this dataset.\nPath: " << path << "\nGDAL: " << CPLGetLastErrorMsg() << "\n";
        GDALDriver* openFileGdb = GetGDALDriverManager()->GetDriverByName("OpenFileGDB");
        GDALDriver* fileGdb = GetGDALDriverManager()->GetDriverByName("FileGDB");
        error << "OpenFileGDB driver: " << (openFileGdb ? "available" : "NOT REGISTERED") << "\n";
        error << "FileGDB driver: " << (fileGdb ? "available" : "not installed");
        return env->NewStringUTF(error.str().c_str());
    }
    std::ostringstream out;
    out << "Driver: " << (ds->GetDriver() ? ds->GetDriver()->GetDescription() : "unknown") << "\n";
    if (ds->GetRasterCount() > 0) {
        out << "Type: Raster\nSize: " << ds->GetRasterXSize() << " x " << ds->GetRasterYSize() << "\nBands: " << ds->GetRasterCount() << "\n";
        const char* projection = ds->GetProjectionRef();
        out << "CRS: " << ((projection && *projection) ? projection : "not declared") << "\n";
        for (int b = 1; b <= ds->GetRasterCount(); ++b) {
            GDALRasterBand* band = ds->GetRasterBand(b);
            int hasNoData = FALSE; const double nd = band->GetNoDataValue(&hasNoData);
            out << "Band " << b << ": " << GDALGetDataTypeName(band->GetRasterDataType());
            if (hasNoData) out << ", NoData=" << nd;
            out << "\n";
        }
    }
    if (ds->GetLayerCount() > 0) {
        out << "Type: Vector\nLayers: " << ds->GetLayerCount() << "\n";
        for (int i = 0; i < ds->GetLayerCount(); ++i) {
            OGRLayer* layer = ds->GetLayer(i);
            if (layer) out << "- " << layer->GetName() << " (" << layer->GetFeatureCount(FALSE) << " features)\n";
        }
    }
    GDALClose(ds);
    return env->NewStringUTF(out.str().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeVectorLayers(JNIEnv* env, jobject, jstring jpath) {
    const std::string path = jstringValue(env, jpath);
    GDALAllRegister();
    CPLErrorReset();
    GDALDataset* ds = static_cast<GDALDataset*>(GDALOpenEx(path.c_str(), GDAL_OF_READONLY | GDAL_OF_VECTOR | GDAL_OF_VERBOSE_ERROR, nullptr, nullptr, nullptr));
    if (!ds) return env->NewStringUTF("");
    std::ostringstream out;
    for (int i = 0; i < ds->GetLayerCount(); ++i) {
        OGRLayer* layer = ds->GetLayer(i);
        if (layer) { if (i) out << "\n"; out << layer->GetName(); }
    }
    GDALClose(ds);
    return env->NewStringUTF(out.str().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeReadVector(JNIEnv* env, jobject, jstring jpath, jstring jlayerName) {
    const std::string path = jstringValue(env, jpath);
    const std::string layerName = jstringValue(env, jlayerName);
    GDALAllRegister();
    GDALDataset* ds = static_cast<GDALDataset*>(GDALOpenEx(path.c_str(), GDAL_OF_READONLY | GDAL_OF_VECTOR, nullptr, nullptr, nullptr));
    if (!ds) return env->NewStringUTF("ERROR: GDAL could not open vector dataset");
    OGRLayer* layer = layerName.empty() ? (ds->GetLayerCount() ? ds->GetLayer(0) : nullptr) : ds->GetLayerByName(layerName.c_str());
    if (!layer) { GDALClose(ds); return env->NewStringUTF("ERROR: Vector layer not found"); }
    std::ostringstream json;
    json << "{\"type\":\"FeatureCollection\",\"features\":[";
    layer->ResetReading(); OGRFeature* feature = nullptr; bool first = true;
    OGRSpatialReference wgs84;
    wgs84.SetWellKnownGeogCS("WGS84");
    wgs84.SetAxisMappingStrategy(OAMS_TRADITIONAL_GIS_ORDER);
    const OGRSpatialReference* sourceSrs = layer->GetSpatialRef();
    bool transformFailed = false;
    while ((feature = layer->GetNextFeature()) != nullptr) {
        OGRFeature* exportFeature = feature->Clone();
        OGRGeometry* geometry = exportFeature ? exportFeature->GetGeometryRef() : nullptr;
        if (geometry && !sourceSrs) {
            transformFailed = true;
        } else if (geometry && sourceSrs && !sourceSrs->IsSame(&wgs84)) {
            OGRSpatialReference sourceCopy(*sourceSrs);
            sourceCopy.SetAxisMappingStrategy(OAMS_TRADITIONAL_GIS_ORDER);
            OGRCoordinateTransformation* transform = OGRCreateCoordinateTransformation(&sourceCopy, &wgs84);
            if (!transform || geometry->transform(transform) != OGRERR_NONE) transformFailed = true;
            if (transform) OGRCoordinateTransformation::DestroyCT(transform);
        }
        if (transformFailed) {
            if (exportFeature) OGRFeature::DestroyFeature(exportFeature);
            OGRFeature::DestroyFeature(feature);
            break;
        }
        if (exportFeature) {
            if (!first) json << ",";
            first = false;
            json << "{\"type\":\"Feature\",\"id\":" << exportFeature->GetFID() << ",\"geometry\":";
            if (geometry) {
                char* geomJson = OGR_G_ExportToJson(OGRGeometry::ToHandle(geometry));
                json << (geomJson ? geomJson : "null");
                if (geomJson) CPLFree(geomJson);
            } else json << "null";
            json << ",\"properties\":{";
            const OGRFeatureDefn* definition = exportFeature->GetDefnRef();
            for (int field = 0; field < exportFeature->GetFieldCount(); ++field) {
                if (field) json << ",";
                const char* fieldName = definition->GetFieldDefn(field)->GetNameRef();
                auto quote = [](const std::string& value) {
                    std::ostringstream q; q << "\"";
                    for (unsigned char ch : value) {
                        if (ch == '\\' || ch == '\"') q << '\\' << ch;
                        else if (ch == '\n') q << "\\n";
                        else if (ch == '\r') q << "\\r";
                        else if (ch == '\t') q << "\\t";
                        else if (ch < 0x20) { const char* hex = "0123456789abcdef"; q << "\\u00" << hex[ch >> 4] << hex[ch & 15]; }
                        else q << ch;
                    }
                    q << "\""; return q.str();
                };
                json << quote(fieldName ? fieldName : "field_" + std::to_string(field));
                json << ":";
                if (exportFeature->IsFieldSetAndNotNull(field)) json << quote(exportFeature->GetFieldAsString(field));
                else json << "null";
            }
            json << "}}";
            OGRFeature::DestroyFeature(exportFeature);
        }
        OGRFeature::DestroyFeature(feature);
    }
    json << "]}";
    GDALClose(ds);
    if (transformFailed) return env->NewStringUTF("ERROR: Could not transform this layer to WGS84. Its CRS may be missing or invalid; check the PRJ or dataset CRS definition.");
    return env->NewStringUTF(json.str().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeDrivers(JNIEnv* env, jobject) {
    GDALAllRegister(); std::ostringstream out;
    for (int i = 0; i < GDALGetDriverCount(); ++i) {
        GDALDriver* d = GetGDALDriverManager()->GetDriver(i);
        if (d) out << d->GetDescription() << "\n";
    }
    return env->NewStringUTF(out.str().c_str());
}

struct AgisRampStop { double p; int r; int g; int b; };

// Render a GDAL-readable raster to a compact RGBA PNG for MapLibre ImageSource.
// Returns JSON with a WGS84 corner quad and output dimensions.
extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeRenderRaster(JNIEnv* env, jobject, jstring jpath, jstring joutPath, jint jband, jint jrenderer, jint jramp, jboolean jreverse, jstring jcustomColors, jint jclassCount, jint jmaxDimension) {
    const std::string path = jstringValue(env, jpath);
    const std::string outPath = jstringValue(env, joutPath);
    const std::string customColorText = jstringValue(env, jcustomColors);
    const int rendererMode = static_cast<int>(jrenderer), selectedBand = static_cast<int>(jband), rampId = static_cast<int>(jramp);
    const bool reverseRamp = (jreverse == JNI_TRUE);
    const int classCount = std::max(2, std::min(20, static_cast<int>(jclassCount)));
    const int requestedMaxDim = std::max(512, std::min(8192, static_cast<int>(jmaxDimension)));
    GDALAllRegister();
    GDALDataset* ds = static_cast<GDALDataset*>(GDALOpenEx(path.c_str(), GDAL_OF_READONLY | GDAL_OF_RASTER, nullptr, nullptr, nullptr));
    if (!ds) return env->NewStringUTF("ERROR: GDAL could not open this raster dataset.");
    const int srcW = ds->GetRasterXSize(), srcH = ds->GetRasterYSize(), bands = ds->GetRasterCount();
    if (srcW < 1 || srcH < 1 || bands < 1) { GDALClose(ds); return env->NewStringUTF("ERROR: Raster has no readable pixels."); }
    double gt[6];
    if (ds->GetGeoTransform(gt) != CE_None) { GDALClose(ds); return env->NewStringUTF("ERROR: Raster has no geotransform and cannot be placed on the map."); }
    OGRSpatialReference wgs84;
    wgs84.SetWellKnownGeogCS("WGS84");
    wgs84.SetAxisMappingStrategy(OAMS_TRADITIONAL_GIS_ORDER);
    const OGRSpatialReference* dsSrs = ds->GetSpatialRef();
    if (!dsSrs) { GDALClose(ds); return env->NewStringUTF("ERROR: Raster CRS is missing. Define its CRS before display."); }
    OGRSpatialReference sourceSrs(*dsSrs);
    sourceSrs.SetAxisMappingStrategy(OAMS_TRADITIONAL_GIS_ORDER);
    OGRCoordinateTransformation* transform = OGRCreateCoordinateTransformation(&sourceSrs, &wgs84);
    if (!transform) { GDALClose(ds); return env->NewStringUTF("ERROR: Raster CRS could not be transformed to WGS84."); }
    double px[4] = {0.0, static_cast<double>(srcW), static_cast<double>(srcW), 0.0};
    double py[4] = {0.0, 0.0, static_cast<double>(srcH), static_cast<double>(srcH)};
    double lon[4], lat[4];
    for (int i = 0; i < 4; ++i) {
        lon[i] = gt[0] + px[i] * gt[1] + py[i] * gt[2];
        lat[i] = gt[3] + px[i] * gt[4] + py[i] * gt[5];
    }
    const bool cornersOk = transform->Transform(4, lon, lat);
    OGRCoordinateTransformation::DestroyCT(transform);
    if (!cornersOk) { GDALClose(ds); return env->NewStringUTF("ERROR: Raster extent could not be transformed to WGS84."); }

    const int maxDim = requestedMaxDim; // Re-render at a higher source resolution as the map zooms in.
    double scale = std::min(1.0, std::min(static_cast<double>(maxDim) / srcW, static_cast<double>(maxDim) / srcH));
    const int outW = std::max(1, static_cast<int>(std::round(srcW * scale)));
    const int outH = std::max(1, static_cast<int>(std::round(srcH * scale)));
    const size_t count = static_cast<size_t>(outW) * static_cast<size_t>(outH);
    std::vector<std::vector<float>> values;
    std::vector<double> mins, maxs, nodata;
    std::vector<int> hasNodata;
    const bool singleBandMode = (rendererMode == 1 || rendererMode == 2 || rendererMode == 3);
    if (selectedBand < 1 || selectedBand > bands) { GDALClose(ds); return env->NewStringUTF("ERROR: Selected raster band does not exist."); }
    const int readBands = singleBandMode ? 1 : std::min(bands, 4);
    values.resize(readBands); mins.resize(readBands); maxs.resize(readBands); nodata.resize(readBands); hasNodata.resize(readBands);
    for (int b = 0; b < readBands; ++b) {
        GDALRasterBand* band = ds->GetRasterBand(singleBandMode ? selectedBand : b + 1);
        values[b].resize(count);
        double mm[2] = {0.0, 0.0};
        if (band->ComputeRasterMinMax(FALSE, mm) != CE_None) { GDALClose(ds); return env->NewStringUTF("ERROR: Could not calculate raster display stretch."); }
        mins[b] = mm[0]; maxs[b] = mm[1];
        nodata[b] = band->GetNoDataValue(&hasNodata[b]);
        if (band->RasterIO(GF_Read, 0, 0, srcW, srcH, values[b].data(), outW, outH, GDT_Float32, 0, 0, nullptr) != CE_None) {
            GDALClose(ds); return env->NewStringUTF("ERROR: Could not read raster pixels.");
        }
    }
    GDALDriver* memDriver = GetGDALDriverManager()->GetDriverByName("MEM");
    GDALDriver* pngDriver = GetGDALDriverManager()->GetDriverByName("PNG");
    if (!memDriver || !pngDriver) { GDALClose(ds); return env->NewStringUTF("ERROR: GDAL MEM or PNG driver is unavailable."); }
    GDALDataset* mem = memDriver->Create("", outW, outH, 4, GDT_Byte, nullptr);
    if (!mem) { GDALClose(ds); return env->NewStringUTF("ERROR: Could not create raster preview image."); }
    // Explicit color interpretations ensure PNG CreateCopy writes real RGBA data.
    mem->GetRasterBand(1)->SetColorInterpretation(GCI_RedBand);
    mem->GetRasterBand(2)->SetColorInterpretation(GCI_GreenBand);
    mem->GetRasterBand(3)->SetColorInterpretation(GCI_BlueBand);
    mem->GetRasterBand(4)->SetColorInterpretation(GCI_AlphaBand);
    std::vector<unsigned char> rgba(count);
    std::vector<AgisRampStop> customStops;
    {
        std::stringstream colorStream(customColorText);
        std::string token;
        while (std::getline(colorStream, token, ',')) {
            if (token.size() != 6) continue;
            try {
                const int rgb = std::stoi(token, nullptr, 16);
                customStops.push_back({0.0,
                    (rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255});
            } catch (...) { /* Ignore malformed custom stop values. */ }
        }
        if (customStops.size() >= 2) {
            const double denominator = static_cast<double>(customStops.size() - 1);
            for (size_t i = 0; i < customStops.size(); ++i)
                customStops[i].p = static_cast<double>(i) / denominator;
        }
    }

    auto palette = [&](double t, int ramp, bool reverse) -> std::array<unsigned char, 3> {
        static const AgisRampStop viridis[]={{0,68,1,84},{0.25,59,82,139},{0.5,33,145,140},{0.75,94,201,98},{1,253,231,37}};
        static const AgisRampStop terrain[]={{0,40,80,160},{0.25,30,150,190},{0.45,70,150,80},{0.65,190,170,90},{0.82,150,100,60},{1,245,245,235}};
        static const AgisRampStop spectral[]={{0,158,1,66},{0.2,213,62,79},{0.4,244,109,67},{0.6,171,221,164},{0.8,102,194,165},{1,50,136,189}};
        static const AgisRampStop plasma[]={{0,13,8,135},{0.25,126,3,168},{0.5,204,71,120},{0.75,248,149,64},{1,240,249,33}};
        static const AgisRampStop jet[]={{0,0,0,128},{0.25,0,255,255},{0.5,0,255,0},{0.75,255,255,0},{1,128,0,0}};
        static const AgisRampStop gray[]={{0,0,0,0},{1,255,255,255}};
        const AgisRampStop* stops=gray; int n=2;
        if(ramp==1){stops=viridis;n=5;}else if(ramp==2){stops=terrain;n=6;}else if(ramp==3){stops=spectral;n=6;}else if(ramp==4){stops=plasma;n=5;}else if(ramp==5){stops=jet;n=5;}
        else if(ramp==6 && customStops.size()>=2){stops=customStops.data();n=static_cast<int>(customStops.size());}
        if(reverse)t=1.0-t;t=std::max(0.0,std::min(1.0,t));int k=0;while(k<n-2&&t>stops[k+1].p)++k;
        const double f=(t-stops[k].p)/(stops[k+1].p-stops[k].p);
        return {{static_cast<unsigned char>(std::round(stops[k].r+f*(stops[k+1].r-stops[k].r))),
                 static_cast<unsigned char>(std::round(stops[k].g+f*(stops[k+1].g-stops[k].g))),
                 static_cast<unsigned char>(std::round(stops[k].b+f*(stops[k+1].b-stops[k].b)))}};
    };
    auto stretch = [&](float v, int b) -> unsigned char {
        if (!std::isfinite(v)) return 0;
        const double range = maxs[b] - mins[b];
        if (range <= 0.0) return 128;
        double scaled = (static_cast<double>(v) - mins[b]) * 255.0 / range;
        return static_cast<unsigned char>(std::max(0.0, std::min(255.0, scaled)));
    };
    for (int outBand = 0; outBand < 4; ++outBand) {
        if (outBand == 3) {
            for (size_t i = 0; i < count; ++i) {
                bool valid = true;
                for (int b = 0; b < std::min(readBands, 3); ++b)
                    if (hasNodata[b] && values[b][i] == static_cast<float>(nodata[b])) valid = false;
                if (readBands >= 4 && values[3][i] == 0) valid = false;
                rgba[i] = valid ? 255 : 0;
            }
        } else if (singleBandMode && (rendererMode == 1 || rendererMode == 3)) {
            for (size_t i = 0; i < count; ++i) {
                const double range=maxs[0]-mins[0];
                double t=(range>0.0&&std::isfinite(values[0][i]))?std::max(0.0,std::min(1.0,(static_cast<double>(values[0][i])-mins[0])/range)):0.0;
                if (rendererMode == 3) { const int cls = std::min(classCount - 1, static_cast<int>(t * classCount)); t = (static_cast<double>(cls) + 0.5) / classCount; }
                const auto color=palette(t,rampId,reverseRamp);rgba[i]=color[outBand];
            }
        } else {
            int sourceBand=(readBands>=3)?outBand:0;
            if(readBands==2&&outBand<3)sourceBand=0;
            for(size_t i=0;i<count;++i)rgba[i]=stretch(values[sourceBand][i],sourceBand);
            if(singleBandMode&&reverseRamp)for(size_t i=0;i<count;++i)rgba[i]=static_cast<unsigned char>(255-rgba[i]);
        }
        if (mem->GetRasterBand(outBand + 1)->RasterIO(GF_Write, 0, 0, outW, outH, rgba.data(), outW, outH, GDT_Byte, 0, 0, nullptr) != CE_None) {
            GDALClose(mem); GDALClose(ds); return env->NewStringUTF("ERROR: Could not write raster preview image.");
        }
    }
    char** options = nullptr;
    mem->FlushCache();
    GDALDataset* png = pngDriver->CreateCopy(outPath.c_str(), mem, FALSE, options, nullptr, nullptr);
    GDALClose(mem);
    GDALClose(ds);
    if (!png) return env->NewStringUTF("ERROR: Could not save raster preview PNG.");
    GDALClose(png);
    std::ostringstream out;
    out.precision(12);
    out << "{\"width\":" << outW << ",\"height\":" << outH << ",\"minValue\":" << mins[0] << ",\"maxValue\":" << maxs[0] << ",\"topLeft\":[" << lon[0] << "," << lat[0]
        << "],\"topRight\":[" << lon[1] << "," << lat[1] << "],\"bottomRight\":[" << lon[2] << "," << lat[2]
        << "],\"bottomLeft\":[" << lon[3] << "," << lat[3] << "]}";
    return env->NewStringUTF(out.str().c_str());
}


// Render one XYZ/Web-Mercator tile directly from the original raster.
// MapLibre requests only tiles intersecting the current viewport; the Android
// tile server caches the resulting PNGs on disk.
extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeRenderRasterTile(
    JNIEnv* env, jobject, jstring jpath, jstring joutPath,
    jint jz, jint jx, jint jy, jint jband, jint jredBand, jint jgreenBand, jint jblueBand,
    jint jrenderer, jint jramp, jboolean jreverse, jstring jcustomColors, jint jclassCount) {
    const std::string path = jstringValue(env, jpath);
    const std::string outPath = jstringValue(env, joutPath);
    const std::string customText = jstringValue(env, jcustomColors);
    const int z = static_cast<int>(jz), x = static_cast<int>(jx), y = static_cast<int>(jy);
    const int selectedBand = static_cast<int>(jband);
    const int rgbBands[3] = {static_cast<int>(jredBand), static_cast<int>(jgreenBand), static_cast<int>(jblueBand)};
    const int renderer = static_cast<int>(jrenderer), ramp = static_cast<int>(jramp);
    const bool reverse = jreverse == JNI_TRUE;
    const int classes = std::max(2, std::min(20, static_cast<int>(jclassCount)));
    if (z < 0 || z > 22 || x < 0 || y < 0 || x >= (1 << z) || y >= (1 << z))
        return env->NewStringUTF("ERROR: Invalid XYZ tile coordinate.");
    GDALAllRegister();
    GDALDataset* src = static_cast<GDALDataset*>(GDALOpenEx(
        path.c_str(), GDAL_OF_READONLY | GDAL_OF_RASTER, nullptr, nullptr, nullptr));
    if (!src) return env->NewStringUTF("ERROR: GDAL could not open source raster.");
    const int bandCount = src->GetRasterCount();
    if (bandCount < 1 || selectedBand < 1 || selectedBand > bandCount ||
        rgbBands[0] < 1 || rgbBands[0] > bandCount || rgbBands[1] < 1 || rgbBands[1] > bandCount ||
        rgbBands[2] < 1 || rgbBands[2] > bandCount) {
        GDALClose(src); return env->NewStringUTF("ERROR: Invalid raster band.");
    }
    const double origin = 20037508.342789244;
    const double span = (2.0 * origin) / static_cast<double>(1 << z);
    double tileGt[6] = {-origin + x * span, span / 256.0, 0.0,
                        origin - y * span, 0.0, -span / 256.0};
    OGRSpatialReference webMercator;
    webMercator.importFromEPSG(3857);
    webMercator.SetAxisMappingStrategy(OAMS_TRADITIONAL_GIS_ORDER);
    char* targetWkt = nullptr;
    webMercator.exportToWkt(&targetWkt);
    GDALDriver* memDriver = GetGDALDriverManager()->GetDriverByName("MEM");
    GDALDriver* pngDriver = GetGDALDriverManager()->GetDriverByName("PNG");
    if (!memDriver || !pngDriver || !targetWkt) {
        CPLFree(targetWkt); GDALClose(src);
        return env->NewStringUTF("ERROR: GDAL MEM/PNG driver unavailable.");
    }
    // Reproject all source bands into a compact 256px tile. Float32 preserves
    // source values until the display stretch/palette is applied below.
    GDALDataset* warped = memDriver->Create("", 256, 256, bandCount, GDT_Float32, nullptr);
    if (!warped) {
        CPLFree(targetWkt); GDALClose(src);
        return env->NewStringUTF("ERROR: Could not allocate raster tile.");
    }
    warped->SetGeoTransform(tileGt);
    warped->SetProjection(targetWkt);
    const char* sourceWkt = src->GetProjectionRef();
    if (!sourceWkt || !*sourceWkt) {
        CPLFree(targetWkt); GDALClose(warped); GDALClose(src);
        return env->NewStringUTF("ERROR: Raster CRS is missing.");
    }
    double sourceGt[6], inverseGt[6];
    if (src->GetGeoTransform(sourceGt) != CE_None || !GDALInvGeoTransform(sourceGt, inverseGt)) {
        CPLFree(targetWkt); GDALClose(warped); GDALClose(src);
        return env->NewStringUTF("ERROR: Raster geotransform is invalid.");
    }
    OGRSpatialReference sourceSrs;
    sourceSrs.SetFromUserInput(sourceWkt);
    sourceSrs.SetAxisMappingStrategy(OAMS_TRADITIONAL_GIS_ORDER);
    OGRCoordinateTransformation* tileToSource =
        OGRCreateCoordinateTransformation(&webMercator, &sourceSrs);
    if (!tileToSource) {
        CPLFree(targetWkt); GDALClose(warped); GDALClose(src);
        return env->NewStringUTF("ERROR: Could not transform XYZ tile coordinates.");
    }
    std::vector<double> tileXs(256 * 256), tileYs(256 * 256);
    for (int row = 0; row < 256; ++row) for (int col = 0; col < 256; ++col) {
        const int i = row * 256 + col;
        tileXs[i] = tileGt[0] + (col + 0.5) * tileGt[1];
        tileYs[i] = tileGt[3] + (row + 0.5) * tileGt[5];
    }
    std::vector<int> transformSuccess(256 * 256, FALSE);
    tileToSource->Transform(256 * 256, tileXs.data(), tileYs.data(), nullptr, transformSuccess.data());
    OGRCoordinateTransformation::DestroyCT(tileToSource);
    std::vector<unsigned char> coverage(256 * 256, 0);
    for (int i = 0; i < 256 * 256; ++i) {
        if (!transformSuccess[i]) continue;
        const double pixel = inverseGt[0] + tileXs[i] * inverseGt[1] + tileYs[i] * inverseGt[2];
        const double line = inverseGt[3] + tileXs[i] * inverseGt[4] + tileYs[i] * inverseGt[5];
        if (std::isfinite(pixel) && std::isfinite(line) &&
            pixel >= 0.0 && line >= 0.0 &&
            pixel < src->GetRasterXSize() && line < src->GetRasterYSize())
            coverage[i] = 1;
    }
    CPLErr warpResult = GDALReprojectImage(src, sourceWkt,
        warped, targetWkt, GRA_Bilinear, 0.0, 0.0, nullptr, nullptr, nullptr);
    CPLFree(targetWkt);
    if (warpResult != CE_None) {
        GDALClose(warped); GDALClose(src);
        return env->NewStringUTF("ERROR: GDAL could not reproject this raster tile.");
    }
    const bool single = (renderer == 1 || renderer == 2 || renderer == 3);
    const int displayBands = single ? 1 : 3;
    std::vector<std::vector<float>> values(displayBands, std::vector<float>(256 * 256));
    std::vector<double> mins(displayBands), maxs(displayBands), nodata(displayBands);
    std::vector<int> hasNodata(displayBands, FALSE);
    for (int i = 0; i < displayBands; ++i) {
        const int sourceBand = single ? selectedBand : rgbBands[i];
        GDALRasterBand* srcBand = src->GetRasterBand(sourceBand);
        GDALRasterBand* tileBand = warped->GetRasterBand(sourceBand);
        double mm[2] = {0.0, 0.0};
        srcBand->ComputeRasterMinMax(FALSE, mm);
        mins[i] = mm[0]; maxs[i] = mm[1];
        nodata[i] = srcBand->GetNoDataValue(&hasNodata[i]);
        if (tileBand->RasterIO(GF_Read, 0, 0, 256, 256, values[i].data(),
            256, 256, GDT_Float32, 0, 0, nullptr) != CE_None) {
            GDALClose(warped); GDALClose(src);
            return env->NewStringUTF("ERROR: Could not read warped tile pixels.");
        }
    }
    std::vector<AgisRampStop> customStops;
    {
        std::stringstream stream(customText); std::string token;
        while (std::getline(stream, token, ',')) {
            if (token.size() != 6) continue;
            try {
                int rgb = std::stoi(token, nullptr, 16);
                customStops.push_back({0.0, (rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255});
            } catch (...) {}
        }
        if (customStops.size() >= 2) {
            for (size_t i = 0; i < customStops.size(); ++i)
                customStops[i].p = static_cast<double>(i) / (customStops.size() - 1);
        }
    }
    auto colorAt = [&](double t) -> std::array<unsigned char, 3> {
        static const AgisRampStop viridis[]={{0,68,1,84},{0.25,59,82,139},{0.5,33,145,140},{0.75,94,201,98},{1,253,231,37}};
        static const AgisRampStop terrain[]={{0,40,80,160},{0.25,30,150,190},{0.45,70,150,80},{0.65,190,170,90},{0.82,150,100,60},{1,245,245,235}};
        static const AgisRampStop spectral[]={{0,158,1,66},{0.2,213,62,79},{0.4,244,109,67},{0.6,171,221,164},{0.8,102,194,165},{1,50,136,189}};
        static const AgisRampStop plasma[]={{0,13,8,135},{0.25,126,3,168},{0.5,204,71,120},{0.75,248,149,64},{1,240,249,33}};
        static const AgisRampStop jet[]={{0,0,0,128},{0.25,0,255,255},{0.5,0,255,0},{0.75,255,255,0},{1,128,0,0}};
        static const AgisRampStop gray[]={{0,0,0,0},{1,255,255,255}};
        const AgisRampStop* stops=gray; int n=2;
        if(ramp==1){stops=viridis;n=5;} else if(ramp==2){stops=terrain;n=6;}
        else if(ramp==3){stops=spectral;n=6;} else if(ramp==4){stops=plasma;n=5;}
        else if(ramp==5){stops=jet;n=5;}
        else if(ramp==6 && customStops.size()>=2){stops=customStops.data();n=static_cast<int>(customStops.size());}
        if(reverse)t=1.0-t; t=std::max(0.0,std::min(1.0,t));
        int k=0; while(k<n-2 && t>stops[k+1].p) ++k;
        const double f=(t-stops[k].p)/(stops[k+1].p-stops[k].p);
        return {{static_cast<unsigned char>(std::round(stops[k].r+f*(stops[k+1].r-stops[k].r))),
                 static_cast<unsigned char>(std::round(stops[k].g+f*(stops[k+1].g-stops[k].g))),
                 static_cast<unsigned char>(std::round(stops[k].b+f*(stops[k+1].b-stops[k].b)))}};
    };
    GDALDataset* rgba = memDriver->Create("", 256, 256, 4, GDT_Byte, nullptr);
    if (!rgba) { GDALClose(warped); GDALClose(src); return env->NewStringUTF("ERROR: Could not allocate RGBA tile."); }
    rgba->GetRasterBand(1)->SetColorInterpretation(GCI_RedBand);
    rgba->GetRasterBand(2)->SetColorInterpretation(GCI_GreenBand);
    rgba->GetRasterBand(3)->SetColorInterpretation(GCI_BlueBand);
    rgba->GetRasterBand(4)->SetColorInterpretation(GCI_AlphaBand);
    std::vector<unsigned char> channel(256 * 256);
    for (int c = 0; c < 4; ++c) {
        for (int i = 0; i < 256 * 256; ++i) {
            bool valid = coverage[i] != 0;
            for (int b = 0; b < displayBands; ++b)
                if (hasNodata[b] && values[b][i] == static_cast<float>(nodata[b])) valid = false;
            if (c == 3) channel[i] = valid ? 255 : 0;
            else if (single && (renderer == 1 || renderer == 3)) {
                const double range = maxs[0] - mins[0];
                double t = range > 0 && std::isfinite(values[0][i])
                    ? std::max(0.0, std::min(1.0, (values[0][i] - mins[0]) / range)) : 0.0;
                if (renderer == 3) t = (std::min(classes - 1, static_cast<int>(t * classes)) + 0.5) / classes;
                channel[i] = colorAt(t)[c];
            } else {
                const int b = single ? 0 : std::min(c, displayBands - 1);
                const double range = maxs[b] - mins[b];
                double v = range > 0 && std::isfinite(values[b][i])
                    ? (values[b][i] - mins[b]) * 255.0 / range : 128.0;
                if (single && reverse) v = 255.0 - v;
                channel[i] = static_cast<unsigned char>(std::max(0.0, std::min(255.0, v)));
            }
            if (!valid) channel[i] = 0;
        }
        rgba->GetRasterBand(c + 1)->RasterIO(GF_Write, 0, 0, 256, 256,
            channel.data(), 256, 256, GDT_Byte, 0, 0, nullptr);
    }
    GDALDataset* png = pngDriver->CreateCopy(outPath.c_str(), rgba, FALSE, nullptr, nullptr, nullptr);
    GDALClose(rgba); GDALClose(warped); GDALClose(src);
    if (!png) return env->NewStringUTF("ERROR: Could not save XYZ raster tile.");
    GDALClose(png);
    return env->NewStringUTF("OK");
}
