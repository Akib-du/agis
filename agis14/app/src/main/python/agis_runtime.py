"""Embedded GIS Python runtime for aGIS Mobile.

The app bundles Android ARM64 builds of NumPy, GDAL/OGR Python bindings,
and Rasterio, all targeting CPython 3.13 and Android API 24.
"""
import platform
import os
import numpy as np


def numpy_status():
    """Run small in-memory smoke tests for the packaged Python GIS stack."""
    lines = [
        f"Python: {platform.python_version()}",
        f"Architecture: {platform.machine()}",
        f"NumPy: {np.__version__}",
    ]

    # Exercise the GDAL/OGR Python bindings against the app's native libgdal.
    try:
        from osgeo import gdal, ogr, osr, gdal_array

        gdal_version = gdal.VersionInfo("RELEASE_NAME")
        lines.append(f"GDAL Python bindings: {gdal_version}")
        lines.append(f"GDAL driver count: {gdal.GetDriverCount()}")

        required_drivers = ("GTiff", "GPKG", "OpenFileGDB", "MEM")
        driver_status = {
            name: gdal.GetDriverByName(name) is not None
            for name in required_drivers
        }
        lines.append("GDAL drivers: " + ", ".join(
            f"{name}={'OK' if found else 'missing'}"
            for name, found in driver_status.items()
        ))

        mem_driver = gdal.GetDriverByName("MEM")
        if mem_driver is None:
            raise RuntimeError("GDAL MEM driver is unavailable")
        dataset = mem_driver.Create("", 2, 2, 1, gdal.GDT_Byte)
        sample = np.array([[1, 2], [3, 4]], dtype=np.uint8)
        dataset.GetRasterBand(1).WriteArray(sample)
        read_back = gdal_array.BandReadAsArray(dataset.GetRasterBand(1))
        if not np.array_equal(sample, read_back):
            raise RuntimeError("GDAL/NumPy MEM raster round-trip mismatch")
        lines.append(f"osgeo raster-array test: {read_back.tolist()}")

        srs = osr.SpatialReference()
        srs.ImportFromEPSG(4326)
        if not srs.ExportToWkt():
            raise RuntimeError("PROJ could not create EPSG:4326")
        lines.append("OSR/PROJ test: EPSG:4326 OK")
        lines.append(f"OGR drivers: GPKG={ogr.GetDriverByName('GPKG') is not None}, "
                     f"OpenFileGDB={ogr.GetDriverByName('OpenFileGDB') is not None}")
        dataset = None
    except Exception as exc:
        lines.append(f"osgeo ERROR: {type(exc).__name__}: {exc}")

    # Exercise Rasterio through the same packaged libgdal.
    try:
        import rasterio
        from rasterio.io import MemoryFile

        lines.append(f"Rasterio: {rasterio.__version__}")
        lines.append(f"Rasterio GDAL: {rasterio.__gdal_version__}")
        with MemoryFile() as memory_file:
            with memory_file.open(
                driver="GTiff",
                width=2,
                height=2,
                count=1,
                dtype="uint8",
                crs="EPSG:4326",
                transform=rasterio.transform.from_origin(90.0, 24.0, 0.01, 0.01),
            ) as destination:
                destination.write(np.array([[5, 6], [7, 8]], dtype=np.uint8), 1)
            with memory_file.open() as dataset:
                values = dataset.read(1)
                if values.tolist() != [[5, 6], [7, 8]]:
                    raise RuntimeError("Rasterio MemoryFile round-trip mismatch")
                lines.append(f"Rasterio GeoTIFF test: {values.tolist()}")
    except Exception as exc:
        lines.append(f"Rasterio ERROR: {type(exc).__name__}: {exc}")

    return "\n".join(lines)


def _raster_write(path, data, profile):
    import rasterio
    profile = dict(profile)
    profile.update(driver="GTiff", count=1, dtype=str(data.dtype), compress="deflate")
    with rasterio.open(path, "w", **profile) as dst:
        dst.write(data, 1)
    return path


def raster_calculate(input_path, output_path, expression):
    """Evaluate a constrained NumPy raster expression; band 1 is exposed as A."""
    import ast
    import operator
    import rasterio
    allowed_nodes = (ast.Expression, ast.BinOp, ast.UnaryOp, ast.Constant, ast.Name,
                     ast.Add, ast.Sub, ast.Mult, ast.Div, ast.Pow, ast.Mod,
                     ast.USub, ast.UAdd, ast.Call, ast.Load)
    tree = ast.parse(expression, mode="eval")
    if any(not isinstance(node, allowed_nodes) for node in ast.walk(tree)):
        raise ValueError("Expression contains an unsupported operation")
    allowed_names = {"A", "abs", "sqrt", "log", "log10", "exp", "minimum", "maximum"}
    if any(isinstance(node, ast.Name) and node.id not in allowed_names for node in ast.walk(tree)):
        raise ValueError("Use A and supported NumPy functions only")
    if any(isinstance(node, ast.Call) and not isinstance(node.func, ast.Name) for node in ast.walk(tree)):
        raise ValueError("Only direct NumPy function calls are allowed")
    funcs = {"abs": np.abs, "sqrt": np.sqrt, "log": np.log, "log10": np.log10,
             "exp": np.exp, "minimum": np.minimum, "maximum": np.maximum}
    with rasterio.open(input_path) as src:
        a = src.read(1, masked=True).filled(np.nan).astype("float32")
        result = eval(compile(tree, "<raster-expression>", "eval"),
                      {"__builtins__": {}}, {"A": a, **funcs})
        result = np.asarray(result, dtype="float32")
        if result.shape != a.shape:
            raise ValueError("Expression must return a raster with the same dimensions")
        profile = src.profile.copy()
    return _raster_write(output_path, result, profile)


def raster_reclassify(input_path, output_path, classes=5):
    import rasterio
    classes = int(classes)
    if classes < 2 or classes > 100:
        raise ValueError("Class count must be between 2 and 100")
    with rasterio.open(input_path) as src:
        a = src.read(1, masked=True).filled(np.nan).astype("float32")
        valid = np.isfinite(a)
        if not valid.any():
            raise ValueError("Raster has no valid numeric cells")
        edges = np.linspace(float(np.nanmin(a)), float(np.nanmax(a)), classes + 1)
        out = np.zeros(a.shape, dtype="uint8")
        out[valid] = np.digitize(a[valid], edges[1:-1], right=False) + 1
        profile = src.profile.copy()
    profile.update(nodata=0)
    return _raster_write(output_path, out, profile)


def raster_clip_bounds(input_path, output_path, west, south, east, north):
    import rasterio
    from rasterio.windows import from_bounds
    with rasterio.open(input_path) as src:
        if east <= west or north <= south:
            raise ValueError("Clip bounds must have west < east and south < north")
        window = from_bounds(west, south, east, north, src.transform)
        window = window.round_offsets().round_lengths()
        data = src.read(1, window=window, boundless=False)
        if data.size == 0:
            raise ValueError("Clip bounds do not intersect the raster")
        profile = src.profile.copy()
        profile.update(width=data.shape[1], height=data.shape[0],
                       transform=src.window_transform(window), count=1)
    return _raster_write(output_path, data, profile)


def raster_resample(input_path, output_path, width, height):
    import rasterio
    from rasterio.enums import Resampling
    from rasterio.warp import reproject
    with rasterio.open(input_path) as src:
        width, height = int(width), int(height)
        if width < 1 or height < 1 or width > 20000 or height > 20000:
            raise ValueError("Output dimensions must be 1–20000 pixels")
        data = np.empty((height, width), dtype="float32")
        transform = src.transform * src.transform.scale(src.width / width, src.height / height)
        reproject(source=rasterio.band(src, 1), destination=data,
                  src_transform=src.transform, src_crs=src.crs,
                  dst_transform=transform, dst_crs=src.crs,
                  resampling=Resampling.bilinear)
        profile = src.profile.copy()
        profile.update(width=width, height=height, transform=transform, count=1, dtype="float32")
    return _raster_write(output_path, data, profile)


def raster_terrain(input_path, output_path, processing):
    from osgeo import gdal
    if processing not in ("slope", "aspect", "hillshade"):
        raise ValueError("Terrain operation must be slope, aspect or hillshade")
    result = gdal.DEMProcessing(output_path, input_path, processing)
    if result is None:
        raise RuntimeError("GDAL DEMProcessing failed")
    result.FlushCache()
    result = None
    return output_path


def raster_statistics(path):
    import rasterio
    with rasterio.open(path) as src:
        values = src.read(1, masked=True).compressed().astype("float64")
        if values.size == 0:
            raise ValueError("Raster has no valid cells")
        return {
            "width": src.width, "height": src.height, "crs": str(src.crs),
            "nodata": src.nodata, "valid_cells": int(values.size),
            "min": float(values.min()), "max": float(values.max()),
            "mean": float(values.mean()), "std": float(values.std())
        }


def raster_convert(input_path, output_path):
    from osgeo import gdal
    fmt = "GTiff"
    ds = gdal.Open(input_path)
    if ds is None:
        raise RuntimeError("GDAL could not open the source raster")
    out = gdal.Translate(output_path, ds, format=fmt)
    if out is None:
        raise RuntimeError("GDAL raster conversion failed")
    out.FlushCache()
    out = None
    ds = None
    return output_path


def vector_convert(geojson_text, output_path):
    from osgeo import gdal
    import tempfile
    src_path = output_path + ".source.geojson"
    with open(src_path, "w", encoding="utf-8") as stream:
        stream.write(geojson_text)
    fmt = {"gpkg": "GPKG", "kml": "KML", "geojson": "GeoJSON", "json": "GeoJSON"}.get(
        output_path.rsplit(".", 1)[-1].lower())
    if not fmt:
        raise ValueError("Supported vector outputs: .gpkg, .kml, .geojson")
    src = gdal.OpenEx(src_path, gdal.OF_VECTOR)
    if src is None:
        raise RuntimeError("Could not create temporary GeoJSON source")
    out = gdal.VectorTranslate(output_path, src, format=fmt)
    if out is None:
        raise RuntimeError("GDAL vector conversion failed")
    out = None
    src = None
    try:
        os.remove(src_path)
    except OSError:
        pass
    return output_path


def raster_to_polygon(input_path, output_path):
    from osgeo import gdal, ogr, osr
    src = gdal.Open(input_path)
    if src is None:
        raise RuntimeError("Could not open raster")
    band = src.GetRasterBand(1)
    driver = ogr.GetDriverByName("GPKG")
    if os.path.exists(output_path):
        os.remove(output_path)
    vector = driver.CreateDataSource(output_path)
    srs = osr.SpatialReference()
    projection = src.GetProjection()
    if projection:
        srs.ImportFromWkt(projection)
    layer = vector.CreateLayer("raster_polygons", srs=srs, geom_type=ogr.wkbPolygon)
    field = ogr.FieldDefn("value", ogr.OFTReal)
    layer.CreateField(field)
    gdal.Polygonize(band, band.GetMaskBand(), layer, 0, [], callback=None)
    vector = None
    src = None
    return output_path


def polygon_to_raster(geojson_text, output_path, pixel_size=30):
    from osgeo import gdal, ogr, osr
    import tempfile
    src_path = output_path + ".source.geojson"
    with open(src_path, "w", encoding="utf-8") as stream:
        stream.write(geojson_text)
    vector = ogr.Open(src_path)
    if vector is None:
        raise RuntimeError("Could not open vector features")
    layer = vector.GetLayer(0)
    extent = layer.GetExtent()
    pixel_size = float(pixel_size)
    if pixel_size <= 0:
        raise ValueError("Pixel size must be greater than zero")
    min_x, max_x, min_y, max_y = extent
    width = max(1, int(np.ceil((max_x - min_x) / pixel_size)))
    height = max(1, int(np.ceil((max_y - min_y) / pixel_size)))
    srs = layer.GetSpatialRef()
    wkt = srs.ExportToWkt() if srs else None
    target = gdal.GetDriverByName("GTiff").Create(output_path, width, height, 1, gdal.GDT_Byte,
                                                   options=["COMPRESS=DEFLATE"])
    target.SetGeoTransform((min_x, pixel_size, 0, max_y, 0, -pixel_size))
    if wkt:
        target.SetProjection(wkt)
    target.GetRasterBand(1).Fill(0)
    gdal.RasterizeLayer(target, [1], layer, burn_values=[1])
    target.FlushCache()
    target = None
    vector = None
    try:
        os.remove(src_path)
    except OSError:
        pass
    return output_path

def array_calculation(values):
    """Return basic numeric diagnostics for a nested numeric list."""
    array = np.asarray(values, dtype=np.float64)
    if array.size == 0:
        raise ValueError("At least one numeric value is required")
    return {
        "shape": tuple(array.shape),
        "sum": float(np.sum(array)),
        "mean": float(np.mean(array)),
        "min": float(np.min(array)),
        "max": float(np.max(array)),
    }


def rasterio_metadata(path):
    """Return practical metadata for a GDAL-readable raster using Rasterio."""
    import rasterio

    with rasterio.open(path) as dataset:
        return {
            "driver": dataset.driver,
            "width": dataset.width,
            "height": dataset.height,
            "count": dataset.count,
            "dtype": list(dataset.dtypes),
            "crs": str(dataset.crs) if dataset.crs else None,
            "transform": tuple(dataset.transform),
            "bounds": tuple(dataset.bounds),
            "nodata": dataset.nodata,
        }
