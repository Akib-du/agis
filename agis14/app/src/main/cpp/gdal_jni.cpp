#include <jni.h>
#include <gdal_priv.h>
#include <gdal_utils.h>
#include <cpl_string.h>
#include <ogrsf_frmts.h>
#include <cpl_conv.h>
#include <string>
#include <sstream>
#include <vector>
#include <algorithm>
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

// Render a GDAL-readable raster to a compact RGBA PNG for MapLibre ImageSource.
// Returns JSON with a WGS84 corner quad and output dimensions.
extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeRenderRaster(JNIEnv* env, jobject, jstring jpath, jstring joutPath) {
    const std::string path = jstringValue(env, jpath);
    const std::string outPath = jstringValue(env, joutPath);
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

    const int maxDim = 2048;
    double scale = std::min(1.0, std::min(static_cast<double>(maxDim) / srcW, static_cast<double>(maxDim) / srcH));
    const int outW = std::max(1, static_cast<int>(std::round(srcW * scale)));
    const int outH = std::max(1, static_cast<int>(std::round(srcH * scale)));
    const size_t count = static_cast<size_t>(outW) * static_cast<size_t>(outH);
    std::vector<std::vector<float>> values;
    std::vector<double> mins, maxs, nodata;
    std::vector<int> hasNodata;
    const int readBands = std::min(bands, 4);
    values.resize(readBands); mins.resize(readBands); maxs.resize(readBands); nodata.resize(readBands); hasNodata.resize(readBands);
    for (int b = 0; b < readBands; ++b) {
        GDALRasterBand* band = ds->GetRasterBand(b + 1);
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
    std::vector<unsigned char> rgba(count);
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
        } else {
            int sourceBand = (readBands >= 3) ? outBand : 0;
            if (readBands == 2 && outBand < 3) sourceBand = 0;
            for (size_t i = 0; i < count; ++i) rgba[i] = stretch(values[sourceBand][i], sourceBand);
        }
        if (mem->GetRasterBand(outBand + 1)->RasterIO(GF_Write, 0, 0, outW, outH, rgba.data(), outW, outH, GDT_Byte, 0, 0, nullptr) != CE_None) {
            GDALClose(mem); GDALClose(ds); return env->NewStringUTF("ERROR: Could not write raster preview image.");
        }
    }
    char** options = nullptr;
    GDALDataset* png = pngDriver->CreateCopy(outPath.c_str(), mem, FALSE, options, nullptr, nullptr);
    GDALClose(mem);
    GDALClose(ds);
    if (!png) return env->NewStringUTF("ERROR: Could not save raster preview PNG.");
    GDALClose(png);
    std::ostringstream out;
    out.precision(12);
    out << "{\"width\":" << outW << ",\"height\":" << outH << ",\"topLeft\":[" << lon[0] << "," << lat[0]
        << "],\"topRight\":[" << lon[1] << "," << lat[1] << "],\"bottomRight\":[" << lon[2] << "," << lat[2]
        << "],\"bottomLeft\":[" << lon[3] << "," << lat[3] << "]}";
    return env->NewStringUTF(out.str().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeConvertVector(JNIEnv* env, jobject,
                                                  jstring jinput, jstring joutput,
                                                  jstring jdriver, jstring jlayerName) {
    const std::string input = jstringValue(env, jinput);
    const std::string output = jstringValue(env, joutput);
    const std::string driverName = jstringValue(env, jdriver);
    const std::string layerName = jstringValue(env, jlayerName);
    GDALAllRegister();
    CPLErrorReset();
    GDALDataset* source = static_cast<GDALDataset*>(GDALOpenEx(input.c_str(), GDAL_OF_VECTOR | GDAL_OF_READONLY, nullptr, nullptr, nullptr));
    if (!source) return env->NewStringUTF(("ERROR: Cannot open input vector: " + std::string(CPLGetLastErrorMsg())).c_str());
    std::string actualDriver = driverName;
    GDALDriver* driver = GetGDALDriverManager()->GetDriverByName(actualDriver.c_str());
    if (!driver && driverName == "FileGDB") {
        actualDriver = "OpenFileGDB";
        driver = GetGDALDriverManager()->GetDriverByName(actualDriver.c_str());
    }
    if (!driver) { GDALClose(source); return env->NewStringUTF(("ERROR: GDAL driver unavailable: " + driverName).c_str()); }
    const char* canCreate = driver->GetMetadataItem(GDAL_DCAP_CREATE);
    if (!canCreate || !CPLTestBool(canCreate)) {
        GDALClose(source);
        return env->NewStringUTF(("ERROR: " + actualDriver + " driver is read-only in this GDAL build; FileGDB export is unavailable.").c_str());
    }
    GDALDataset* destination = driver->Create(output.c_str(), 0, 0, 0, GDT_Unknown, nullptr);
    if (!destination) {
        std::string error = "ERROR: Could not create output dataset: " + std::string(CPLGetLastErrorMsg());
        GDALClose(source); return env->NewStringUTF(error.c_str());
    }
    int copied = 0;
    for (int i = 0; i < source->GetLayerCount(); ++i) {
        OGRLayer* inputLayer = source->GetLayer(i);
        if (!inputLayer) continue;
        const char* requestedName = (source->GetLayerCount() == 1) ? layerName.c_str() : inputLayer->GetName();
        OGRLayer* outputLayer = destination->CopyLayer(inputLayer, requestedName, nullptr);
        if (!outputLayer) {
            std::string error = "ERROR: Failed to write layer " + std::string(requestedName) + ": " + CPLGetLastErrorMsg();
            GDALClose(destination); GDALClose(source); return env->NewStringUTF(error.c_str());
        }
        ++copied;
    }
    GDALClose(destination); GDALClose(source);
    if (copied == 0) return env->NewStringUTF("ERROR: No vector layers were exported.");
    std::ostringstream result;
    result << "Exported " << copied << " layer(s) using " << actualDriver << " to " << output;
    return env->NewStringUTF(result.str().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agis_app_GdalEngine_nativeRasterTool(JNIEnv* env, jobject,
                                               jstring jinput, jstring joutput,
                                               jstring joperation, jstring jparameters) {
    const std::string input = jstringValue(env, jinput);
    const std::string output = jstringValue(env, joutput);
    const std::string operation = jstringValue(env, joperation);
    const std::string parameters = jstringValue(env, jparameters);
    GDALAllRegister();
    CPLErrorReset();
    GDALDataset* source = static_cast<GDALDataset*>(GDALOpenEx(input.c_str(), GDAL_OF_RASTER | GDAL_OF_READONLY, nullptr, nullptr, nullptr));
    if (!source) return env->NewStringUTF(("ERROR: Cannot open raster: " + std::string(CPLGetLastErrorMsg())).c_str());
    if (operation == "stats") {
        std::ostringstream result;
        result << "Raster: " << source->GetRasterXSize() << " x " << source->GetRasterYSize()
               << " pixels\nBands: " << source->GetRasterCount() << "\n";
        for (int i = 1; i <= source->GetRasterCount(); ++i) {
            double min = 0, max = 0, mean = 0, stddev = 0;
            GDALRasterBand* band = source->GetRasterBand(i);
            if (band->ComputeRasterStatistics(FALSE, &min, &max, &mean, &stddev, nullptr, nullptr) != CE_None) {
                GDALClose(source); return env->NewStringUTF(("ERROR: Statistics failed for band " + std::to_string(i)).c_str());
            }
            result << "Band " << i << " (" << GDALGetDataTypeName(band->GetRasterDataType())
                   << ") min=" << min << " max=" << max << " mean=" << mean << " stddev=" << stddev << "\n";
        }
        GDALClose(source);
        return env->NewStringUTF(result.str().c_str());
    }
    char** args = nullptr;
    args = CSLAddString(args, "-of");
    if (operation == "convert") {
        args = CSLAddString(args, parameters.c_str());
    } else {
        args = CSLAddString(args, "GTiff");
        if (operation == "clip") {
            std::vector<std::string> values;
            std::stringstream stream(parameters); std::string item;
            while (std::getline(stream, item, ',')) values.push_back(item);
            if (values.size() != 4) { CSLDestroy(args); GDALClose(source); return env->NewStringUTF("ERROR: Clip requires ULX, ULY, LRX, LRY."); }
            args = CSLAddString(args, "-projwin");
            for (const auto& value : values) args = CSLAddString(args, value.c_str());
        } else if (operation == "resample") {
            std::vector<std::string> values;
            std::stringstream stream(parameters); std::string item;
            while (std::getline(stream, item, ',')) values.push_back(item);
            if (values.size() < 2) { CSLDestroy(args); GDALClose(source); return env->NewStringUTF("ERROR: Resample requires output width and height."); }
            args = CSLAddString(args, "-outsize");
            args = CSLAddString(args, values[0].c_str());
            args = CSLAddString(args, values[1].c_str());
            args = CSLAddString(args, "-r");
            args = CSLAddString(args, values.size() > 2 ? values[2].c_str() : "bilinear");
        } else {
            CSLDestroy(args); GDALClose(source);
            return env->NewStringUTF("ERROR: Unsupported raster operation.");
        }
    }
    GDALTranslateOptions* options = GDALTranslateOptionsNew(args, nullptr);
    CSLDestroy(args);
    if (!options) { GDALClose(source); return env->NewStringUTF("ERROR: Could not prepare raster processing options."); }
    int usageError = FALSE;
    GDALDataset* result = static_cast<GDALDataset*>(GDALTranslate(output.c_str(), source, options, &usageError));
    GDALTranslateOptionsFree(options);
    GDALClose(source);
    if (!result || usageError) {
        if (result) GDALClose(result);
        return env->NewStringUTF(("ERROR: Raster processing failed: " + std::string(CPLGetLastErrorMsg())).c_str());
    }
    GDALClose(result);
    return env->NewStringUTF(("Raster output written: " + output).c_str());
}
