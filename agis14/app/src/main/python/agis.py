"""ArcPy-inspired Python API for aGIS Mobile (not an Esri ArcPy replacement)."""
import os
import json
import tempfile
from types import SimpleNamespace
import agis_runtime as _rt


def _path(value):
    return os.fspath(value.path if hasattr(value, "path") else value)


def _output(value, suffix=".tif"):
    if value is not None and str(value).strip():
        return os.path.abspath(os.fspath(value))
    fd, path = tempfile.mkstemp(prefix="agis_output_", suffix=suffix)
    os.close(fd)
    os.remove(path)
    return path


def GetLayer(name, layer_id=None):
    return _rt.agis.get_layer(str(name), layer_id=layer_id)


def ListLayers():
    return _rt.agis.layers


get_layer = GetLayer
list_layers = ListLayers


def _copy_raster(in_raster, out_raster, **kwargs):
    from osgeo import gdal
    src_path, dst_path = _path(in_raster), _output(out_raster)
    src = gdal.Open(src_path, gdal.GA_ReadOnly)
    if src is None:
        raise RuntimeError("GDAL cannot open input raster: " + src_path)
    options = {"format": kwargs.pop("format", "GTiff"),
               "creationOptions": kwargs.pop("creation_options", ["COMPRESS=DEFLATE"])}
    if "pixel_type" in kwargs:
        options["outputType"] = kwargs.pop("pixel_type")
    if "nodata" in kwargs:
        options["noData"] = kwargs.pop("nodata")
    result = gdal.Translate(dst_path, src, options=gdal.TranslateOptions(**options))
    if result is None:
        raise RuntimeError(gdal.GetLastErrorMsg() or "CopyRaster failed")
    result = None
    src = None
    return dst_path


def _project_raster(in_raster, out_raster, out_coor_system, **kwargs):
    return _rt.raster_reproject(_path(in_raster), _output(out_raster), str(out_coor_system))


def _resample(in_raster, out_raster, scale_factor, **kwargs):
    return _rt.raster_resample(_path(in_raster), _output(out_raster), float(scale_factor))


def _clip(in_raster, out_raster, rectangle=None, clipping_geometry=None,
          mode="mask", all_touched=False, **kwargs):
    src, dst = _path(in_raster), _output(out_raster)
    if clipping_geometry is not None:
        with open(_path(clipping_geometry), "r", encoding="utf-8") as stream:
            return _rt.raster_clip_by_geojson(src, dst, stream.read(),
                                              mode=mode, all_touched=all_touched)
    if rectangle is None:
        raise ValueError("Provide rectangle=(minX,minY,maxX,maxY) or clipping_geometry.")
    values = ([float(v) for v in rectangle.replace(",", " ").split()]
              if isinstance(rectangle, str) else [float(v) for v in rectangle])
    if len(values) != 4:
        raise ValueError("rectangle must contain minX, minY, maxX, maxY.")
    return _rt.raster_clip_bounds(src, dst, *values)


def _statistics(in_raster, **kwargs):
    return _rt.raster_statistics(_path(in_raster))


def _raster_calculator(expression, output_raster, inputs=None, resampling="bilinear"):
    if not inputs:
        raise ValueError("Pass inputs={'A': raster_a, 'B': raster_b, ...}.")
    normalized = {}
    for key, value in inputs.items():
        if isinstance(value, dict):
            normalized[str(key)] = dict(value, path=_path(value["path"]))
        else:
            normalized[str(key)] = _path(value)
    return _rt.raster_calculator_multi(json.dumps(normalized), str(expression),
                                       _output(output_raster), resampling=resampling)


def _reclassify(in_raster, out_raster, method="equal", class_count=5, breaks=None, **kwargs):
    breaks_text = ",".join(str(v) for v in breaks) if breaks is not None else ""
    return _rt.raster_reclassify(_path(in_raster), _output(out_raster),
                                 method=method, class_count=class_count,
                                 breaks_text=breaks_text)


def _dem(in_raster, out_raster, product, **kwargs):
    from osgeo import gdal
    src, dst = _path(in_raster), _output(out_raster)
    options = gdal.DEMProcessingOptions(
        computeEdges=bool(kwargs.pop("compute_edges", False)),
        scale=float(kwargs.pop("scale", 1.0)),
        alg=kwargs.pop("method", "Horn"),
        **({"slopeFormat": kwargs.pop("slope_format")} if product == "slope" and "slope_format" in kwargs else {}),
        **({"zeroForFlat": bool(kwargs.pop("zero_for_flat"))} if "zero_for_flat" in kwargs else {})
    )
    result = gdal.DEMProcessing(dst, src, product, options=options)
    if result is None:
        raise RuntimeError(gdal.GetLastErrorMsg() or product.title() + " failed")
    result = None
    return dst


def _slope(in_raster, out_raster, **kwargs):
    return _dem(in_raster, out_raster, "slope", **kwargs)


def _aspect(in_raster, out_raster, **kwargs):
    return _dem(in_raster, out_raster, "aspect", **kwargs)


def _raster_to_polygon(in_raster, out_polygon_features, **kwargs):
    return _rt.raster_to_polygon(_path(in_raster), _output(out_polygon_features, ".gpkg"))


def _polygon_to_raster(in_features, out_raster, cell_size=0.001, **kwargs):
    with open(_path(in_features), "r", encoding="utf-8") as stream:
        geojson = stream.read()
    return _rt.vector_to_raster(geojson, _output(out_raster), float(cell_size))


def _buffer(in_features, out_feature_class, buffer_distance_or_field, quadrant_segments=8, **kwargs):
    from osgeo import ogr
    src_path, dst_path = _path(in_features), _output(out_feature_class, ".gpkg")
    src = ogr.Open(src_path, 0)
    if src is None:
        raise RuntimeError("OGR cannot open input vector: " + src_path)
    layer = src.GetLayer(0)
    if layer is None:
        raise RuntimeError("Input vector has no readable layer.")
    target = ogr.GetDriverByName("GPKG").CreateDataSource(dst_path)
    if target is None:
        raise RuntimeError("Could not create output GeoPackage.")
    out = target.CreateLayer("buffer", layer.GetSpatialRef(), ogr.wkbUnknown)
    out.CreateField(ogr.FieldDefn("source_fid", ogr.OFTInteger64))
    distance = float(buffer_distance_or_field)
    for feature in layer:
        geom = feature.GetGeometryRef()
        if geom is None:
            continue
        buffered = geom.Buffer(distance, int(quadrant_segments))
        if buffered is None or buffered.IsEmpty():
            continue
        item = ogr.Feature(out.GetLayerDefn())
        item.SetField("source_fid", int(feature.GetFID()))
        item.SetGeometry(buffered)
        if out.CreateFeature(item) != 0:
            raise RuntimeError("Could not write buffered feature.")
        item = None
    target = None
    src = None
    return dst_path


def _intersect(in_features, out_feature_class, **kwargs):
    from osgeo import ogr
    if not isinstance(in_features, (list, tuple)) or len(in_features) < 2:
        raise ValueError("Intersect expects at least two vector layers.")
    datasets = [ogr.Open(_path(item), 0) for item in in_features[:2]]
    if any(ds is None for ds in datasets):
        raise RuntimeError("OGR could not open every input vector.")
    left, right = datasets[0].GetLayer(0), datasets[1].GetLayer(0)
    dst_path = _output(out_feature_class, ".gpkg")
    target = ogr.GetDriverByName("GPKG").CreateDataSource(dst_path)
    if target is None:
        raise RuntimeError("Could not create output GeoPackage.")
    out = target.CreateLayer("intersect", left.GetSpatialRef(), ogr.wkbUnknown)
    out.CreateField(ogr.FieldDefn("input_fid", ogr.OFTInteger64))
    out.CreateField(ogr.FieldDefn("overlay_fid", ogr.OFTInteger64))
    for a in left:
        ga = a.GetGeometryRef()
        if ga is None:
            continue
        right.SetSpatialFilter(ga)
        right.ResetReading()
        for b in right:
            gb = b.GetGeometryRef()
            if gb is None:
                continue
            overlap = ga.Intersection(gb)
            if overlap is None or overlap.IsEmpty():
                continue
            item = ogr.Feature(out.GetLayerDefn())
            item.SetField("input_fid", int(a.GetFID()))
            item.SetField("overlay_fid", int(b.GetFID()))
            item.SetGeometry(overlap)
            if out.CreateFeature(item) != 0:
                raise RuntimeError("Could not write intersect feature.")
            item = None
    right.SetSpatialFilter(None)
    target = None
    datasets = None
    return dst_path


management = SimpleNamespace(
    CopyRaster=_copy_raster, ProjectRaster=_project_raster,
    Resample=_resample, Clip=_clip, CalculateStatistics=_statistics,
)
sa = SimpleNamespace(
    Slope=_slope, Aspect=_aspect, Reclassify=_reclassify,
    RasterCalculator=_raster_calculator,
)
analysis = SimpleNamespace(Buffer=_buffer, Intersect=_intersect)
conversion = SimpleNamespace(
    RasterToPolygon=_raster_to_polygon, PolygonToRaster=_polygon_to_raster,
)
# These read the app's live Contents. Add/Remove require an Android UI bridge,
# so they are deliberately not exposed until that bridge is implemented.
mapping = SimpleNamespace(ListLayers=ListLayers, GetLayer=GetLayer)
