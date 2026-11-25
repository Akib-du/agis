"""Embedded GIS Python runtime for aGIS Mobile.

The app bundles Android ARM64 builds of NumPy, GDAL/OGR Python bindings,
and Rasterio, all targeting CPython 3.13 and Android API 24.
"""
import platform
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
            "resolution": (abs(dataset.transform.a), abs(dataset.transform.e)),
            "resolution_units": "map units per pixel" if dataset.crs and dataset.crs.is_projected else "degrees per pixel",
            "bounds": tuple(dataset.bounds),
            "nodata": dataset.nodata,
        }


# ---- aGIS processing toolbox -------------------------------------------------

def raster_composite_rgb(red_path, green_path, blue_path, output_path):
    """Create an RGB GeoTIFF from three single-band rasters, aligned to the red input grid."""
    import rasterio
    from rasterio.vrt import WarpedVRT
    from rasterio.enums import Resampling

    with rasterio.open(red_path) as red, rasterio.open(green_path) as green, rasterio.open(blue_path) as blue:
        if red.count < 1 or green.count < 1 or blue.count < 1:
            raise ValueError("Each input must contain at least one raster band.")
        if red.crs is None:
            raise ValueError("The Red reference raster must have a defined CRS.")
        profile = red.profile.copy()
        profile.update(driver="GTiff", count=3, compress="deflate")
        with WarpedVRT(green, crs=red.crs, transform=red.transform,
                       width=red.width, height=red.height,
                       resampling=Resampling.bilinear) as green_vrt, \
             WarpedVRT(blue, crs=red.crs, transform=red.transform,
                       width=red.width, height=red.height,
                       resampling=Resampling.bilinear) as blue_vrt:
            with rasterio.open(output_path, "w", **profile) as dst:
                dst.write(red.read(1), 1)
                dst.write(green_vrt.read(1), 2)
                dst.write(blue_vrt.read(1), 3)
                dst.set_band_description(1, "Red")
                dst.set_band_description(2, "Green")
                dst.set_band_description(3, "Blue")
                dst.update_tags(1, channel="Red")
                dst.update_tags(2, channel="Green")
                dst.update_tags(3, channel="Blue")
    return {"output": output_path, "bands": 3, "channels": ["Red", "Green", "Blue"]}


def raster_calculator(input_path, expression, output_path):
    """Backward-compatible single-input wrapper for the multi-raster calculator."""
    import json
    return raster_calculator_multi(json.dumps({"A": input_path}), expression, output_path)


def raster_calculator_multi(inputs_json, expression, output_path, resampling="bilinear"):
    """Evaluate map algebra after warping every input onto raster A's exact grid."""
    import ast
    import json
    from contextlib import ExitStack
    import rasterio
    from rasterio.vrt import WarpedVRT
    from rasterio.enums import Resampling

    raw_inputs = json.loads(inputs_json) if isinstance(inputs_json, str) else dict(inputs_json)
    if not raw_inputs:
        raise ValueError("Select at least one input raster (A, B, C...).")
    allowed_bands = set("ABCDEFGH")
    if any(key not in allowed_bands for key in raw_inputs):
        raise ValueError("Raster variables must be named A through H.")
    if "A" not in raw_inputs:
        raise ValueError("Input raster A is required.")
    inputs = {}
    for key, value in raw_inputs.items():
        if isinstance(value, str):
            inputs[key] = {"path": value, "band": 1}
        else:
            inputs[key] = {"path": value["path"], "band": int(value.get("band", 1))}

    functions = {
        "sqrt": np.sqrt, "log": np.log, "log10": np.log10, "exp": np.exp,
        "abs": np.abs, "sin": np.sin, "cos": np.cos, "tan": np.tan,
        "arcsin": np.arcsin, "arccos": np.arccos, "arctan": np.arctan,
        "power": np.power, "minimum": np.minimum, "maximum": np.maximum,
        "where": np.where, "Con": np.where, "clip": np.clip,
        "IsNull": np.isnan, "isnull": np.isnan,
        "floor": np.floor, "ceil": np.ceil, "round": np.round,
        "sign": np.sign, "sinh": np.sinh, "cosh": np.cosh,
    }
    operators = (
        ast.Expression, ast.BinOp, ast.UnaryOp, ast.Add, ast.Sub, ast.Mult,
        ast.Div, ast.Pow, ast.Mod, ast.USub, ast.UAdd, ast.Not, ast.Invert,
        ast.BitAnd, ast.BitOr, ast.And, ast.Or, ast.Compare, ast.Gt, ast.GtE,
        ast.Lt, ast.LtE, ast.Eq, ast.NotEq, ast.Call, ast.Name, ast.Load,
        ast.Constant, ast.IfExp,
    )
    tree = ast.parse(expression.replace("^", "**"), mode="eval")
    for node in ast.walk(tree):
        if not isinstance(node, operators):
            raise ValueError("Unsupported syntax. Use raster variables, arithmetic, comparisons and listed functions.")
        if isinstance(node, ast.Name) and node.id not in set(inputs) | set(functions):
            raise ValueError("Unknown raster/function name: " + node.id)
        if isinstance(node, ast.Call):
            if not isinstance(node.func, ast.Name) or node.func.id not in functions:
                raise ValueError("Only listed raster calculator functions are allowed.")
            if node.keywords:
                raise ValueError("Use positional function arguments only.")
    code = compile(tree, "<aGIS-raster-calculator>", "eval")
    resampling_name = str(resampling).lower()
    if resampling_name not in ("nearest", "bilinear", "cubic"):
        raise ValueError("Resampling must be nearest, bilinear, or cubic.")
    resampling_method = getattr(Resampling, resampling_name)

    with ExitStack() as stack:
        sources = {key: stack.enter_context(rasterio.open(item["path"])) for key, item in inputs.items()}
        ref = sources["A"]
        if ref.crs is None:
            raise ValueError("Reference raster A has no CRS. Define its CRS before automatic alignment.")
        aligned = {}
        for key, ds in sources.items():
            band_number = inputs[key]["band"]
            if band_number < 1 or band_number > ds.count:
                raise ValueError("Input " + key + " requests band " + str(band_number) +
                                 " but the raster has " + str(ds.count) + " band(s).")
            same_grid = (ds.width == ref.width and ds.height == ref.height and
                         ds.transform == ref.transform and ds.crs == ref.crs)
            if same_grid:
                aligned[key] = ds
            else:
                if ds.crs is None:
                    raise ValueError("Raster " + key + " has no CRS; automatic alignment requires a defined CRS.")
                aligned[key] = stack.enter_context(WarpedVRT(
                    ds, crs=ref.crs, transform=ref.transform,
                    width=ref.width, height=ref.height,
                    resampling=resampling_method, dtype="float32", nodata=np.nan
                ))
        profile = ref.profile.copy()
        profile.update(driver="GTiff", count=1, dtype="float32", nodata=float("nan"),
                       compress="deflate")
        with rasterio.open(output_path, "w", **profile) as dst:
            for _, window in ref.block_windows(1):
                arrays = {
                    key: aligned[key].read(inputs[key]["band"], window=window, masked=True)
                        .astype("float32").filled(np.nan)
                    for key in inputs
                }
                namespace = dict(arrays)
                namespace.update(functions)
                with np.errstate(all="ignore"):
                    result = eval(code, {"__builtins__": {}}, namespace)
                result = np.asarray(result, dtype="float32")
                if result.ndim == 0:
                    result = np.full((int(window.height), int(window.width)), result, dtype="float32")
                if result.shape != (int(window.height), int(window.width)):
                    raise ValueError("Expression output shape does not match the input raster grid.")
                dst.write(result, 1, window=window)
    return output_path


# ---- Interactive Python window ----------------------------------------------
import json as _json
import os as _os
import tempfile as _tempfile
import time as _time


class _AgisLayer:
    """A layer from the aGIS Contents panel, accessible from Python."""
    def __init__(self, info):
        self.id = info.get("id", "")
        self.name = info.get("name", "")
        self.type = info.get("type", "")
        self.path = info.get("path", "")
        self.crs = info.get("crs", "")
        self.geometry_type = info.get("geometry_type", "")

    def __fspath__(self):
        return self.path

    def __str__(self):
        return self.path

    def __repr__(self):
        return f"<aGIS {self.type} layer: {self.name!r}>"


class _AgisApi:
    def __init__(self):
        self._layers = []

    def set_layers(self, payload):
        self._layers = [_AgisLayer(item) for item in _json.loads(payload or "[]")]

    @property
    def layers(self):
        return list(self._layers)

    def list_layers(self):
        return [{"id": x.id, "name": x.name, "type": x.type, "path": x.path,
                 "crs": x.crs, "geometry_type": x.geometry_type} for x in self._layers]

    def get_layer(self, name, layer_id=None):
        matches = [x for x in self._layers if x.name == name]
        if layer_id:
            matches = [x for x in matches if x.id == layer_id]
        if not matches:
            raise KeyError(f"No Contents layer named {name!r} is currently available")
        return matches[0]


agis = _AgisApi()
_python_console_namespace = {"__name__": "__agis_console__", "np": np, "agis": agis}
_last_plot_path = None


def set_layer_registry(payload):
    """Refresh Python's layer objects from the live Contents panel."""
    agis.set_layers(payload)


def consume_last_plot_path():
    """Return and clear the PNG produced by the most recent plt.show()."""
    global _last_plot_path
    result = _last_plot_path
    _last_plot_path = None
    return result or ""


def execute_python(code):
    """Execute code in a persistent namespace and capture an optional Matplotlib plot."""
    import contextlib
    import io
    import traceback
    global _last_plot_path
    _last_plot_path = None
    namespace = _python_console_namespace
    output = io.StringIO()
    try:
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            # Matplotlib is optional for ordinary Python/GIS operations. Its Android
            # binary wheel must match the bundled NumPy ABI; plotting setup failure
            # should not prevent non-plotting Python code from running.
            try:
                import matplotlib
                matplotlib.use("Agg", force=True)
                import matplotlib.pyplot as plt

                def _agis_show(*args, **kwargs):
                    global _last_plot_path
                    figure = plt.gcf()
                    if figure and figure.axes:
                        path = _os.path.join(_tempfile.gettempdir(),
                                             f"agis_plot_{int(_time.time() * 1000)}.png")
                        figure.savefig(path, dpi=150, bbox_inches="tight")
                        _last_plot_path = path
                        plt.close(figure)

                plt.show = _agis_show
                namespace.setdefault("plt", plt)
            except Exception as plot_error:
                namespace.pop("plt", None)
                output.write("Matplotlib unavailable: " + str(plot_error) + "\\n")

            # Make the public ArcPy-inspired API importable and available as agis/ag.
            import agis as _agis_module
            namespace["agis"] = _agis_module
            namespace.setdefault("ag", _agis_module)
            exec(compile(str(code), "<aGIS-Python-Window>", "exec"), namespace, namespace)
        text = output.getvalue()
        return text if text.strip() else "Code executed successfully."
    except Exception:
        text = output.getvalue()
        return text + traceback.format_exc()

def raster_reproject(input_path, output_path, target_crs):
    import rasterio
    from rasterio.warp import calculate_default_transform, reproject, Resampling
    with rasterio.open(input_path) as src:
        if not src.crs:
            raise ValueError("Input raster has no CRS")
        transform, width, height = calculate_default_transform(
            src.crs, target_crs, src.width, src.height, *src.bounds)
        profile = src.profile.copy()
        profile.update(crs=target_crs, transform=transform, width=width,
                       height=height, driver="GTiff", compress="deflate")
        with rasterio.open(output_path, "w", **profile) as dst:
            for band in range(1, src.count + 1):
                reproject(source=rasterio.band(src, band), destination=rasterio.band(dst, band),
                          src_transform=src.transform, src_crs=src.crs,
                          dst_transform=transform, dst_crs=target_crs,
                          resampling=Resampling.bilinear)
    return output_path


def raster_resample(input_path, output_path, scale):
    import rasterio
    from rasterio.enums import Resampling
    if not (0.05 <= float(scale) <= 20):
        raise ValueError("Scale must be between 0.05 and 20")
    with rasterio.open(input_path) as src:
        width = max(1, int(src.width * float(scale)))
        height = max(1, int(src.height * float(scale)))
        data = src.read(out_shape=(src.count, height, width), resampling=Resampling.bilinear)
        transform = src.transform * src.transform.scale(src.width / width, src.height / height)
        profile = src.profile.copy()
        profile.update(width=width, height=height, transform=transform,
                       driver="GTiff", compress="deflate")
        with rasterio.open(output_path, "w", **profile) as dst:
            dst.write(data)
    return output_path


def raster_statistics(input_path):
    """Calculate reliable per-band statistics, excluding NoData and non-finite cells."""
    import rasterio
    result = []
    with rasterio.open(input_path) as src:
        for i in range(1, src.count + 1):
            band = src.read(i, masked=True)
            values = np.asarray(band.compressed(), dtype=np.float64)
            values = values[np.isfinite(values)]
            if values.size:
                stats = {
                    "band": i, "min": float(values.min()), "max": float(values.max()),
                    "mean": float(values.mean()), "std": float(values.std()),
                    "valid_pixels": int(values.size),
                }
            else:
                stats = {
                    "band": i, "min": None, "max": None, "mean": None,
                    "std": None, "valid_pixels": 0,
                }
            stats.update({
                "width": int(src.width), "height": int(src.height),
                "crs": str(src.crs) if src.crs else None,
                "nodata": src.nodata,
            })
            result.append(stats)
    return result


def raster_convert(input_path, output_path, driver):
    from osgeo import gdal
    allowed = {"GTiff": "GTiff", "PNG": "PNG", "JPEG": "JPEG", "VRT": "VRT"}
    if driver not in allowed:
        raise ValueError("Unsupported output format")
    src = gdal.Open(input_path, gdal.GA_ReadOnly)
    if src is None:
        raise RuntimeError("GDAL could not open the source raster")
    options = ["COMPRESS=DEFLATE"] if driver == "GTiff" else []
    result = gdal.Translate(output_path, src, format=allowed[driver], creationOptions=options)
    if result is None:
        raise RuntimeError(gdal.GetLastErrorMsg() or "Raster conversion failed")
    result = None
    src = None
    return output_path


def export_vector_geojson(geojson_text, layer_name, output_dir, output_format):
    """Export GeoJSON as a Shapefile ZIP or a FileGDB ZIP via OGR."""
    import json, os, shutil, zipfile
    from osgeo import ogr, osr
    os.makedirs(output_dir, exist_ok=True)
    source_path = os.path.join(output_dir, "source.geojson")
    with open(source_path, "w", encoding="utf-8") as f:
        f.write(geojson_text)
    src = ogr.Open(source_path, 0)
    if src is None or src.GetLayerCount() == 0:
        raise RuntimeError("OGR could not read the in-memory vector export")
    safe = "".join(c if c.isalnum() or c == "_" else "_" for c in layer_name) or "features"
    if output_format == "Shapefile":
        # Let GDAL's native VectorTranslate pipeline copy the complete layer.
        # This avoids the slow Python loop which copied every OGR feature individually.
        folder = os.path.join(output_dir, safe)
        os.makedirs(folder, exist_ok=True)
        shp_path = os.path.join(folder, safe + ".shp")
        from osgeo import gdal
        options = gdal.VectorTranslateOptions(
            format="ESRI Shapefile",
            options=["-gt", "65536"],
            layerCreationOptions=["ENCODING=UTF-8"]
        )
        translated = gdal.VectorTranslate(shp_path, source_path, options=options)
        if translated is None:
            raise RuntimeError(gdal.GetLastErrorMsg() or "GDAL could not create the Shapefile")
        translated = None
        src = None
        archive = os.path.join(output_dir, safe + "_shapefile.zip")
        # Fast compression is substantially quicker for large attribute tables/geometries.
        with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=1) as z:
            for root, _, files in os.walk(folder):
                for name in files:
                    path = os.path.join(root, name)
                    z.write(path, os.path.relpath(path, folder))
        return archive
    if output_format == "FileGDB":
        driver = ogr.GetDriverByName("OpenFileGDB") or ogr.GetDriverByName("FileGDB")
        if driver is None:
            raise RuntimeError("No FileGDB creation driver is available in this GDAL build")
        gdb = os.path.join(output_dir, safe + ".gdb")
        ds = driver.CreateDataSource(gdb)
        if ds is None:
            raise RuntimeError("The installed FileGDB driver is read-only or cannot create geodatabases")
        lyr = src.GetLayer(0)
        out = ds.CreateLayer(safe, lyr.GetSpatialRef(), lyr.GetGeomType())
        if out is None:
            raise RuntimeError("Could not create feature class in FileGDB")
        for i in range(lyr.GetLayerDefn().GetFieldCount()):
            out.CreateField(lyr.GetLayerDefn().GetFieldDefn(i))
        for feat in lyr:
            out.CreateFeature(feat)
        ds = None
        archive = os.path.join(output_dir, safe + "_FileGDB.zip")
        with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as z:
            for root, _, files in os.walk(gdb):
                for name in files:
                    path = os.path.join(root, name)
                    z.write(path, os.path.relpath(path, output_dir))
        return archive
    raise ValueError("Unknown vector export format")



def overwrite_vector_layer(source_path, layer_name, geojson_text):
    """Replace features in an existing OGR layer while retaining its field schema."""
    import json
    from osgeo import ogr, osr

    dataset = ogr.Open(source_path, 1)
    if dataset is None:
        raise RuntimeError("The source dataset cannot be opened for update by this GDAL driver.")
    layer = dataset.GetLayerByName(layer_name) if layer_name else None
    if layer is None:
        layer = dataset.GetLayer(0)
    if layer is None:
        dataset = None
        raise RuntimeError("The requested source layer was not found.")

    payload = json.loads(geojson_text)
    features = payload.get("features", [])
    if payload.get("type") == "Feature":
        features = [payload]

    # Preserve the existing schema and add newly introduced attributes as text fields.
    definition = layer.GetLayerDefn()
    existing = {definition.GetFieldDefn(i).GetNameRef() for i in range(definition.GetFieldCount())}
    keys = []
    for item in features:
        for key in (item.get("properties") or {}).keys():
            if key not in keys:
                keys.append(key)
    for key in keys:
        if key not in existing:
            if source_path.lower().endswith(".shp") and len(key) > 10:
                dataset = None
                raise RuntimeError("Shapefile field names are limited to 10 characters: " + key)
            field = ogr.FieldDefn(key, ogr.OFTString)
            if layer.CreateField(field) != 0:
                dataset = None
                raise RuntimeError("Could not add source field: " + key)
    definition = layer.GetLayerDefn()

    # Map display geometries are WGS84; transform them back to the source layer CRS.
    target_srs = layer.GetSpatialRef()
    source_srs = osr.SpatialReference()
    source_srs.ImportFromEPSG(4326)
    source_srs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    transform = None
    if target_srs is not None:
        target_srs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
        if not bool(target_srs.IsSame(source_srs)):
            transform = osr.CoordinateTransformation(source_srs, target_srs)

    layer.ResetReading()
    old_fids = []
    feature = layer.GetNextFeature()
    while feature is not None:
        old_fids.append(feature.GetFID())
        feature = layer.GetNextFeature()
    for fid in old_fids:
        if layer.DeleteFeature(fid) != 0:
            dataset = None
            raise RuntimeError("Could not delete an existing source feature (FID " + str(fid) + ").")

    for item in features:
        geometry_json = item.get("geometry")
        if not geometry_json:
            continue
        geometry = ogr.CreateGeometryFromJson(json.dumps(geometry_json))
        if geometry is None:
            dataset = None
            raise RuntimeError("GDAL could not parse an edited feature geometry.")
        if transform is not None and geometry.Transform(transform) != 0:
            dataset = None
            raise RuntimeError("Could not transform an edited geometry to the source CRS.")
        output_feature = ogr.Feature(definition)
        feature_id = item.get("id")
        try:
            if feature_id is not None:
                output_feature.SetFID(int(feature_id))
        except (TypeError, ValueError, OverflowError):
            pass
        output_feature.SetGeometry(geometry)
        properties = item.get("properties") or {}
        for key, value in properties.items():
            if value is not None and definition.GetFieldIndex(key) >= 0:
                output_feature.SetField(key, str(value))
        if layer.CreateFeature(output_feature) != 0:
            output_feature = None
            dataset = None
            raise RuntimeError("GDAL failed while writing an edited feature.")
        output_feature = None

    layer.SyncToDisk()
    dataset.FlushCache()
    written = len(features)
    dataset = None
    return "Updated " + str(written) + " feature(s) in " + layer_name


def zip_vector_folder(folder_path, output_path):
    """Create a fast ZIP of a complete extracted source dataset folder."""
    import os
    import zipfile
    if not os.path.isdir(folder_path):
        raise RuntimeError("The extracted source folder is no longer available.")
    with zipfile.ZipFile(output_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=1) as archive:
        for root, _, files in os.walk(folder_path):
            for name in files:
                path = os.path.join(root, name)
                archive.write(path, os.path.relpath(path, folder_path))
    if not os.path.isfile(output_path) or os.path.getsize(output_path) == 0:
        raise RuntimeError("Could not package the updated Shapefile source.")
    return output_path


def raster_clip_bounds(input_path, output_path, min_x, min_y, max_x, max_y):
    import rasterio
    from rasterio.windows import from_bounds
    from rasterio.windows import transform as window_transform
    if float(min_x) >= float(max_x) or float(min_y) >= float(max_y):
        raise ValueError("Bounds must satisfy minX < maxX and minY < maxY")
    with rasterio.open(input_path) as src:
        window = from_bounds(float(min_x), float(min_y), float(max_x), float(max_y), src.transform)
        window = window.round_offsets().round_lengths()
        data = src.read(window=window, boundless=False)
        if data.size == 0:
            raise ValueError("Clip bounds do not intersect the raster")
        profile = src.profile.copy()
        profile.update(width=data.shape[2], height=data.shape[1],
                       transform=window_transform(window, src.transform),
                       driver="GTiff", compress="deflate")
        with rasterio.open(output_path, "w", **profile) as dst:
            dst.write(data)
    return output_path


def raster_to_polygon(input_path, output_path):
    from osgeo import gdal, ogr, osr
    src = gdal.Open(input_path, gdal.GA_ReadOnly)
    if src is None:
        raise RuntimeError("Cannot open input raster")
    band = src.GetRasterBand(1)
    driver = ogr.GetDriverByName("GPKG")
    ds = driver.CreateDataSource(output_path)
    srs = osr.SpatialReference()
    projection = src.GetProjection()
    if projection:
        srs.ImportFromWkt(projection)
    layer = ds.CreateLayer("raster_polygons", srs=srs, geom_type=ogr.wkbPolygon)
    layer.CreateField(ogr.FieldDefn("value", ogr.OFTReal))
    gdal.Polygonize(band, band.GetMaskBand(), layer, 0, [], callback=None)
    ds = None
    src = None
    return output_path


def vector_to_raster(geojson_text, output_path, pixel_size):
    import json, os
    from osgeo import gdal, ogr, osr
    pixel = float(pixel_size)
    if pixel <= 0:
        raise ValueError("Pixel size must be greater than zero (in source CRS units)")
    temp = output_path + ".geojson"
    with open(temp, "w", encoding="utf-8") as f:
        f.write(geojson_text)
    vector = ogr.Open(temp, 0)
    if vector is None:
        raise RuntimeError("OGR cannot read the vector input")
    layer = vector.GetLayer(0)
    extent = layer.GetExtent()
    min_x, max_x, min_y, max_y = extent
    width = max(1, int((max_x-min_x)/pixel) + 1)
    height = max(1, int((max_y-min_y)/pixel) + 1)
    srs = layer.GetSpatialRef()
    driver = gdal.GetDriverByName("GTiff")
    raster = driver.Create(output_path, width, height, 1, gdal.GDT_Byte,
                           options=["COMPRESS=DEFLATE"])
    raster.SetGeoTransform((min_x, pixel, 0, max_y, 0, -pixel))
    if srs:
        raster.SetProjection(srs.ExportToWkt())
    band = raster.GetRasterBand(1)
    band.SetNoDataValue(0)
    gdal.RasterizeLayer(raster, [1], layer, burn_values=[1])
    raster = None
    vector = None
    try:
        os.remove(temp)
    except OSError:
        pass
    return output_path


def raster_clip_by_geojson(input_path, output_path, geojson_text, mode="mask",
                           all_touched=False):
    """Clip raster using a loaded GeoJSON vector layer (EPSG:4326)."""
    import json
    import rasterio
    from rasterio.mask import mask
    from rasterio.warp import transform_geom

    try:
        document = json.loads(geojson_text)
    except Exception as exc:
        raise ValueError("Invalid vector layer GeoJSON: " + str(exc))
    if document.get("type") == "FeatureCollection":
        features = document.get("features", [])
    elif document.get("type") == "Feature":
        features = [document]
    else:
        raise ValueError("Vector layer must be a GeoJSON Feature or FeatureCollection")
    geometries = [f.get("geometry") for f in features if f.get("geometry")]
    if not geometries:
        raise ValueError("Selected vector layer contains no usable geometries")

    with rasterio.open(input_path) as src:
        if src.crs is None:
            raise ValueError("Input raster has no CRS; cannot align the vector clip layer")
        projected = [
            transform_geom("EPSG:4326", src.crs, geometry, precision=-1)
            for geometry in geometries
        ]
        if mode == "extent":
            # Compute the union bounding rectangle directly from GeoJSON coordinates.
            xs, ys = [], []
            def collect(value):
                if isinstance(value, (list, tuple)):
                    if len(value) >= 2 and isinstance(value[0], (int, float)) and isinstance(value[1], (int, float)):
                        xs.append(float(value[0])); ys.append(float(value[1]))
                    else:
                        for child in value:
                            collect(child)
            for geometry in projected:
                collect(geometry.get("coordinates", []))
            if not xs or not ys:
                raise ValueError("Could not calculate the vector layer extent")
            min_x, max_x, min_y, max_y = min(xs), max(xs), min(ys), max(ys)
            clip_shapes = [{
                "type": "Polygon",
                "coordinates": [[
                    [min_x, min_y], [max_x, min_y], [max_x, max_y],
                    [min_x, max_y], [min_x, min_y]
                ]]
            }]
        elif mode == "mask":
            clip_shapes = projected
        else:
            raise ValueError("Clip mode must be 'extent' or 'mask'")

        nodata = src.nodata if src.nodata is not None else 0
        try:
            data, transform = mask(
                src, clip_shapes, crop=True, all_touched=bool(all_touched),
                nodata=nodata, filled=True
            )
        except ValueError as exc:
            raise ValueError("Selected vector layer does not overlap the raster: " + str(exc))
        profile = src.profile.copy()
        profile.update(driver="GTiff", height=data.shape[1], width=data.shape[2],
                       transform=transform, nodata=nodata, compress="deflate")
        with rasterio.open(output_path, "w", **profile) as dst:
            dst.write(data)
    return output_path


# ---- Raster histogram and reclassification ----------------------------------
def raster_histogram_json(input_path):
    """Return a compact 20-bin histogram, excluding NoData and non-finite pixels."""
    import json
    import rasterio
    with rasterio.open(input_path) as src:
        minimum, maximum, total = float("inf"), float("-inf"), 0
        for _, window in src.block_windows(1):
            values = np.asarray(src.read(1, window=window, masked=True).compressed(), dtype=np.float64)
            values = values[np.isfinite(values)]
            if values.size:
                minimum, maximum = min(minimum, float(values.min())), max(maximum, float(values.max()))
                total += int(values.size)
        if total == 0:
            raise ValueError("The selected raster contains no valid numeric pixels.")
        edges = np.linspace(minimum - 0.5, maximum + 0.5, 21) if maximum <= minimum else np.linspace(minimum, maximum, 21)
        counts = np.zeros(20, dtype=np.int64)
        for _, window in src.block_windows(1):
            values = np.asarray(src.read(1, window=window, masked=True).compressed(), dtype=np.float64)
            values = values[np.isfinite(values)]
            if values.size:
                counts += np.histogram(values, bins=edges)[0]
        bins = [{"from": float(edges[i]), "to": float(edges[i + 1]), "count": int(counts[i])} for i in range(len(counts))]
        return json.dumps({"min": minimum, "max": maximum, "valid_pixels": total, "bins": bins})


def raster_reclassify(input_path, output_path, method="equal", class_count=5, breaks_text=""):
    """Reclassify a single-band raster to integer classes, preserving grid and NoData."""
    import rasterio
    mode = str(method).lower()
    if mode not in ("equal", "quantile", "manual"):
        raise ValueError("Choose equal, quantile, or manual classification.")
    with rasterio.open(input_path) as src:
        minimum, maximum = float("inf"), float("-inf")
        for _, window in src.block_windows(1):
            arr = np.asarray(src.read(1, window=window, masked=True).compressed(), dtype=np.float64)
            arr = arr[np.isfinite(arr)]
            if arr.size:
                minimum, maximum = min(minimum, float(arr.min())), max(maximum, float(arr.max()))
        if not np.isfinite(minimum) or not np.isfinite(maximum):
            raise ValueError("The selected raster contains no valid numeric pixels.")
        if mode == "manual":
            try:
                class_breaks = sorted(float(x.strip()) for x in str(breaks_text).split(",") if x.strip())
            except Exception:
                raise ValueError("Manual breaks must be comma-separated numeric values.")
            if not class_breaks or len(class_breaks) > 254:
                raise ValueError("Enter 1–254 manual break values.")
            if any(not np.isfinite(x) for x in class_breaks) or len(set(class_breaks)) != len(class_breaks):
                raise ValueError("Break values must be finite and unique.")
            if any(x <= minimum or x >= maximum for x in class_breaks):
                raise ValueError("Every break must be greater than raster minimum and less than raster maximum.")
        else:
            count = int(class_count)
            if count < 2 or count > 255:
                raise ValueError("Class count must be between 2 and 255.")
            if maximum <= minimum:
                raise ValueError("A constant raster cannot be divided into multiple classes.")
            if mode == "equal":
                class_breaks = np.linspace(minimum, maximum, count + 1)[1:-1].tolist()
            else:
                edges = np.linspace(minimum, maximum, 4097)
                histogram = np.zeros(4096, dtype=np.int64)
                for _, window in src.block_windows(1):
                    arr = np.asarray(src.read(1, window=window, masked=True).compressed(), dtype=np.float64)
                    arr = arr[np.isfinite(arr)]
                    if arr.size:
                        histogram += np.histogram(arr, bins=edges)[0]
                cumulative = np.cumsum(histogram)
                total = int(cumulative[-1])
                class_breaks = sorted(set(float(edges[min(int(np.searchsorted(cumulative, total*q/count)), len(edges)-1)])
                                           for q in range(1, count)))
                if not class_breaks:
                    raise ValueError("Not enough distinct raster values for quantile classes.")
        profile = src.profile.copy()
        profile.update(driver="GTiff", count=1, dtype="uint16", nodata=0, compress="deflate")
        with rasterio.open(output_path, "w", **profile) as dst:
            for _, window in src.block_windows(1):
                masked = src.read(1, window=window, masked=True)
                valid = ~np.ma.getmaskarray(masked)
                values = np.asarray(masked.data, dtype=np.float64)
                valid &= np.isfinite(values)
                result = np.zeros(values.shape, dtype=np.uint16)
                if np.any(valid):
                    result[valid] = np.digitize(values[valid], class_breaks, right=True).astype(np.uint16) + 1
                dst.write(result, 1, window=window)
    return output_path


# ---- Spectral indices, raster stacking and supervised classification --------

def calculate_spectral_indices(inputs_json, selected_json, output_dir):
    """Calculate any requested spectral indices from user-mapped input bands.

    inputs_json maps Blue/Green/Red/RedEdge/NIR/SWIR1/SWIR2 to
    {"path": raster_path, "band": 1-based band number}.
    Every output is aligned to the NIR raster grid.
    """
    import json
    import os
    from contextlib import ExitStack
    import rasterio
    from rasterio.vrt import WarpedVRT
    from rasterio.enums import Resampling

    inputs = json.loads(inputs_json) if isinstance(inputs_json, str) else dict(inputs_json)
    selected = json.loads(selected_json) if isinstance(selected_json, str) else list(selected_json)
    if not inputs or not selected:
        raise ValueError("Select at least one spectral band input and one index.")
    formulas = {
        "NDVI": ({"NIR", "Red"}, lambda b: (b["NIR"] - b["Red"]) / (b["NIR"] + b["Red"])),
        "NDBI": ({"SWIR1", "NIR"}, lambda b: (b["SWIR1"] - b["NIR"]) / (b["SWIR1"] + b["NIR"])),
        "NDMI": ({"NIR", "SWIR1"}, lambda b: (b["NIR"] - b["SWIR1"]) / (b["NIR"] + b["SWIR1"])),
        "NDWI": ({"Green", "NIR"}, lambda b: (b["Green"] - b["NIR"]) / (b["Green"] + b["NIR"])),
        "MNDWI": ({"Green", "SWIR1"}, lambda b: (b["Green"] - b["SWIR1"]) / (b["Green"] + b["SWIR1"])),
        "BSI": ({"SWIR1", "Red", "NIR", "Blue"}, lambda b: ((b["SWIR1"] + b["Red"]) - (b["NIR"] + b["Blue"])) / ((b["SWIR1"] + b["Red"]) + (b["NIR"] + b["Blue"]))),
        "EVI": ({"NIR", "Red", "Blue"}, lambda b: 2.5 * (b["NIR"] - b["Red"]) / (b["NIR"] + 6.0*b["Red"] - 7.5*b["Blue"] + 1.0)),
        "SAVI": ({"NIR", "Red"}, lambda b: 1.5 * (b["NIR"] - b["Red"]) / (b["NIR"] + b["Red"] + 0.5)),
        "GNDVI": ({"NIR", "Green"}, lambda b: (b["NIR"] - b["Green"]) / (b["NIR"] + b["Green"])),
        "NDRE": ({"NIR", "RedEdge"}, lambda b: (b["NIR"] - b["RedEdge"]) / (b["NIR"] + b["RedEdge"])),
        "NBR": ({"NIR", "SWIR2"}, lambda b: (b["NIR"] - b["SWIR2"]) / (b["NIR"] + b["SWIR2"])),
        "NDSI": ({"Green", "SWIR1"}, lambda b: (b["Green"] - b["SWIR1"]) / (b["Green"] + b["SWIR1"])),
        "UI": ({"SWIR2", "NIR"}, lambda b: (b["SWIR2"] - b["NIR"]) / (b["SWIR2"] + b["NIR"])),
        "NDTI": ({"SWIR1", "SWIR2"}, lambda b: (b["SWIR1"] - b["SWIR2"]) / (b["SWIR1"] + b["SWIR2"])),
        "NBR2": ({"SWIR1", "SWIR2"}, lambda b: (b["SWIR1"] - b["SWIR2"]) / (b["SWIR1"] + b["SWIR2"])),
        "AWEI_sh": ({"Blue", "Green", "NIR", "SWIR1", "SWIR2"}, lambda b: b["Blue"] + 2.5*b["Green"] - 1.5*(b["NIR"] + b["SWIR1"]) - 0.25*b["SWIR2"]),
        "AWEI_nsh": ({"Green", "NIR", "SWIR1", "SWIR2"}, lambda b: 4.0*(b["Green"] - b["SWIR1"]) - (0.25*b["NIR"] + 2.75*b["SWIR2"])),
        "BAI": ({"Red", "NIR"}, lambda b: 1.0 / ((0.1-b["Red"])**2 + (0.06-b["NIR"])**2)),
        "IBI": ({"Green", "Red", "NIR", "SWIR1"}, lambda b: (((b["SWIR1"]-b["NIR"])/(b["SWIR1"]+b["NIR"])) - 0.5*((1.5*(b["NIR"]-b["Red"])/(b["NIR"]+b["Red"]+0.5))+((b["Green"]-b["SWIR1"])/(b["Green"]+b["SWIR1"])))) / (((b["SWIR1"]-b["NIR"])/(b["SWIR1"]+b["NIR"])) + 0.5*((1.5*(b["NIR"]-b["Red"])/(b["NIR"]+b["Red"]+0.5))+((b["Green"]-b["SWIR1"])/(b["Green"]+b["SWIR1"]))))),
        "NIRv": ({"Red", "NIR"}, lambda b: ((b["NIR"]-b["Red"])/(b["NIR"]+b["Red"])) * b["NIR"]),
        "VARI": ({"Blue", "Green", "Red"}, lambda b: (b["Green"]-b["Red"])/(b["Green"]+b["Red"]-b["Blue"])),
        "NDGI": ({"Green", "Red"}, lambda b: (b["Green"]-b["Red"])/(b["Green"]+b["Red"])),
        "RVI": ({"Red", "NIR"}, lambda b: b["NIR"]/b["Red"]),
    }
    unknown = [name for name in selected if name not in formulas]
    if unknown:
        raise ValueError("Unknown index: " + ", ".join(unknown))
    needed = set().union(*(formulas[name][0] for name in selected))
    missing = sorted(needed - set(inputs))
    if missing:
        raise ValueError("Assign input rasters for: " + ", ".join(missing))
    os.makedirs(output_dir, exist_ok=True)
    ref_key = "NIR" if "NIR" in inputs else next(iter(inputs))
    outputs = []
    with ExitStack() as stack:
        datasets = {}
        for key, item in inputs.items():
            ds = stack.enter_context(rasterio.open(item["path"]))
            band = int(item.get("band", 1))
            if band < 1 or band > ds.count:
                raise ValueError(f"{key} band {band} is outside its raster band count ({ds.count}).")
            datasets[key] = (ds, band)
        reference, _ = datasets[ref_key]
        if reference.crs is None:
            raise ValueError("Reference raster must have a defined CRS.")
        arrays = {}
        valid = None
        for key in needed:
            ds, band = datasets[key]
            vrt = stack.enter_context(WarpedVRT(ds, crs=reference.crs,
                transform=reference.transform, width=reference.width,
                height=reference.height, resampling=Resampling.bilinear))
            data = vrt.read(band, masked=True).astype("float32").filled(np.nan)
            arrays[key] = data
            mask = np.isfinite(data)
            valid = mask if valid is None else (valid & mask)
        profile = reference.profile.copy()
        profile.update(driver="GTiff", count=1, dtype="float32", nodata=-9999.0,
                       compress="deflate", tiled=True)
        for name in selected:
            required, formula = formulas[name]
            with np.errstate(divide="ignore", invalid="ignore", over="ignore"):
                result = formula(arrays)
            result = np.asarray(result, dtype="float32")
            good = valid & np.isfinite(result)
            out = np.where(good, result, -9999.0).astype("float32")
            target = os.path.join(output_dir, name + ".tif")
            with rasterio.open(target, "w", **profile) as dst:
                dst.write(out, 1)
                dst.set_band_description(1, name)
                dst.update_tags(index=name, formula="spectral index")
            outputs.append({"index": name, "path": target})
    return {"outputs": outputs, "count": len(outputs)}


def raster_composite_stack(inputs_json, output_path, resampling="bilinear"):
    """Stack any number of selected raster bands into one aligned multiband GeoTIFF."""
    import json
    from contextlib import ExitStack
    import rasterio
    from rasterio.vrt import WarpedVRT
    from rasterio.enums import Resampling

    inputs = json.loads(inputs_json) if isinstance(inputs_json, str) else list(inputs_json)
    if len(inputs) < 2:
        raise ValueError("Select at least two raster bands to create a composite stack.")
    method = {"nearest": Resampling.nearest, "cubic": Resampling.cubic}.get(resampling, Resampling.bilinear)
    with ExitStack() as stack:
        opened = []
        for item in inputs:
            ds = stack.enter_context(rasterio.open(item["path"]))
            band = int(item.get("band", 1))
            if band < 1 or band > ds.count:
                raise ValueError(f"Band {band} is outside {item['path']} band count ({ds.count}).")
            opened.append((ds, band, str(item.get("name") or f"Band {len(opened)+1}")))
        reference = opened[0][0]
        if reference.crs is None:
            raise ValueError("The first raster must have a defined CRS.")
        profile = reference.profile.copy()
        profile.update(driver="GTiff", count=len(opened), compress="deflate", tiled=True)
        with rasterio.open(output_path, "w", **profile) as dst:
            for i, (ds, band, label) in enumerate(opened, 1):
                if i == 1:
                    data = ds.read(band)
                else:
                    vrt = stack.enter_context(WarpedVRT(ds, crs=reference.crs,
                        transform=reference.transform, width=reference.width,
                        height=reference.height, resampling=method))
                    data = vrt.read(band)
                dst.write(data, i)
                dst.set_band_description(i, label)
    return {"output": output_path, "bands": len(opened),
            "band_names": [item[2] for item in opened]}


def supervised_classification(raster_path, training_geojson, class_field, method, output_path):
    """Classify a multiband raster using polygon training features.

    Random Forest uses a small NumPy CART forest; SVM uses one-vs-rest linear
    hinge-loss SGD; Maximum Likelihood uses class Gaussian distributions.
    """
    import json
    import random
    import rasterio
    from rasterio.features import geometry_mask
    from rasterio.warp import transform_geom

    geo = json.loads(training_geojson) if isinstance(training_geojson, str) else training_geojson
    features = geo.get("features", [])
    if not features:
        raise ValueError("Training sample layer contains no polygon features.")
    with rasterio.open(raster_path) as src:
        if src.crs is None:
            raise ValueError("Input imagery must have a defined CRS.")
        if src.count < 1:
            raise ValueError("Input imagery has no bands.")
        samples, labels = [], []
        for feature in features:
            props = feature.get("properties") or {}
            label = str(props.get(class_field, "")).strip()
            geom = feature.get("geometry")
            if not label or not geom or geom.get("type") not in ("Polygon", "MultiPolygon"):
                continue
            projected = transform_geom("EPSG:4326", src.crs, geom, precision=-1) if src.crs.to_string() != "EPSG:4326" else geom
            mask = geometry_mask([projected], out_shape=(src.height, src.width),
                                  transform=src.transform, invert=True, all_touched=False)
            if not np.any(mask):
                continue
            pixels = src.read()[:, mask].T.astype("float32")
            if src.nodata is not None:
                valid = np.all(pixels != src.nodata, axis=1)
                pixels = pixels[valid]
            pixels = pixels[np.all(np.isfinite(pixels), axis=1)]
            if len(pixels):
                if len(pixels) > 15000:
                    idx = np.random.default_rng(7).choice(len(pixels), 15000, replace=False)
                    pixels = pixels[idx]
                samples.append(pixels)
                labels.extend([label] * len(pixels))
        if not samples:
            raise ValueError("No raster pixels found inside polygon training samples. Check sample CRS and overlap.")
        X = np.vstack(samples).astype("float64")
        class_names = sorted(set(labels))
        if len(class_names) < 2:
            raise ValueError("At least two training classes are required.")
        y = np.asarray([class_names.index(v) for v in labels], dtype="int32")
        if len(X) > 100000:
            keep = np.random.default_rng(11).choice(len(X), 100000, replace=False)
            X, y = X[keep], y[keep]
        means = X.mean(axis=0)
        scales = X.std(axis=0)
        scales[scales == 0] = 1.0
        Z = (X - means) / scales
        rows, cols = src.height, src.width
        profile = src.profile.copy()
        profile.update(driver="GTiff", count=1, dtype="uint16", nodata=0,
                       compress="deflate", tiled=True)

        def predict_maximum_likelihood(test):
            scores = []
            for cls in range(len(class_names)):
                group = Z[y == cls]
                mu = group.mean(axis=0)
                cov = np.cov(group, rowvar=False) if len(group) > 1 else np.eye(Z.shape[1])
                cov = np.atleast_2d(cov) + np.eye(Z.shape[1]) * 1e-5
                inv = np.linalg.pinv(cov)
                sign, logdet = np.linalg.slogdet(cov)
                delta = test - mu
                scores.append(-0.5 * (np.einsum("ij,jk,ik->i", delta, inv, delta) + (logdet if sign > 0 else 0)))
            return np.argmax(np.stack(scores, axis=1), axis=1)

        def train_svm():
            weights = np.zeros((len(class_names), Z.shape[1]), dtype="float64")
            bias = np.zeros(len(class_names), dtype="float64")
            rng = np.random.default_rng(19)
            for cls in range(len(class_names)):
                target = np.where(y == cls, 1.0, -1.0)
                w = np.zeros(Z.shape[1]); b = 0.0
                for epoch in range(18):
                    order = rng.permutation(len(Z))
                    rate = 0.025 / (1.0 + epoch * 0.08)
                    for ix in order:
                        margin = target[ix] * (np.dot(w, Z[ix]) + b)
                        w *= (1.0 - rate * 0.001)
                        if margin < 1.0:
                            w += rate * target[ix] * Z[ix]
                            b += rate * target[ix]
                weights[cls] = w; bias[cls] = b
            return weights, bias

        def train_forest():
            rng = np.random.default_rng(23)
            trees = []
            feature_count = max(1, int(np.sqrt(Z.shape[1])))
            def build(x, target, depth):
                counts = np.bincount(target, minlength=len(class_names))
                prediction = int(np.argmax(counts))
                if depth >= 9 or len(target) < 12 or np.count_nonzero(counts) <= 1:
                    return (prediction,)
                best = None; best_gain = 0.0
                parent = 1.0 - float(np.sum((counts / len(target)) ** 2))
                for feat in rng.choice(Z.shape[1], feature_count, replace=False):
                    vals = x[:, feat]
                    if float(vals.max()) <= float(vals.min()):
                        continue
                    threshold = float(rng.uniform(np.quantile(vals, 0.15), np.quantile(vals, 0.85)))
                    left = vals <= threshold; right = ~left
                    if left.sum() < 4 or right.sum() < 4:
                        continue
                    def impurity(part):
                        c = np.bincount(part, minlength=len(class_names)) / len(part)
                        return 1.0 - float(np.sum(c*c))
                    gain = parent - (left.sum()*impurity(target[left]) + right.sum()*impurity(target[right]))/len(target)
                    if gain > best_gain:
                        best_gain = gain; best = (int(feat), threshold, left, right)
                if best is None:
                    return (prediction,)
                feat, threshold, left, right = best
                return (feat, threshold, build(x[left], target[left], depth+1), build(x[right], target[right], depth+1))
            for _ in range(12):
                ids = rng.integers(0, len(Z), size=len(Z))
                trees.append(build(Z[ids], y[ids], 0))
            return trees
        normalized_method = method.strip().lower()
        if normalized_method in ("random forest", "randomforest", "rf"):
            model = train_forest()
        elif normalized_method in ("svm", "support vector machine"):
            model = train_svm()
        elif normalized_method in ("maximum likelihood", "maximum_likelihood", "ml"):
            model = None
        else:
            raise ValueError("Choose Random Forest, Support Vector Machine (SVM), or Maximum Likelihood.")

        with rasterio.open(output_path, "w", **profile) as dst:
            block = 256
            for row in range(0, rows, block):
                height = min(block, rows-row)
                data = src.read(window=((row, row+height), (0, cols))).astype("float64")
                cube = data.reshape(src.count, -1).T
                valid = np.all(np.isfinite(cube), axis=1)
                if src.nodata is not None:
                    valid &= np.all(cube != src.nodata, axis=1)
                scaled = (cube - means) / scales
                prediction = np.zeros(len(cube), dtype="uint16")
                indexes = np.where(valid)[0]
                if len(indexes):
                    test = scaled[indexes]
                    if normalized_method in ("maximum likelihood", "maximum_likelihood", "ml"):
                        cls_pred = predict_maximum_likelihood(test)
                    elif normalized_method in ("svm", "support vector machine"):
                        weights, bias = model
                        cls_pred = np.argmax(test @ weights.T + bias, axis=1)
                    else:
                        votes = np.zeros((len(test), len(class_names)), dtype="uint8")
                        def apply_tree(node, data, ids):
                            if len(node) == 1:
                                votes[ids, node[0]] += 1
                                return
                            feat, threshold, left_node, right_node = node
                            left = data[:, feat] <= threshold
                            if np.any(left): apply_tree(left_node, data[left], ids[left])
                            if np.any(~left): apply_tree(right_node, data[~left], ids[~left])
                        for tree in model:
                            apply_tree(tree, test, np.arange(len(test)))
                        cls_pred = np.argmax(votes, axis=1)
                    prediction[indexes] = cls_pred.astype("uint16") + 1
                dst.write(prediction.reshape(height, cols), 1, window=((row, row+height), (0, cols)))
            dst.set_band_description(1, "LULC_Class")
            dst.update_tags(classification_method=method,
                            classes=json.dumps({str(i+1): name for i, name in enumerate(class_names)}))
    return {"output": output_path, "method": method,
            "classes": {str(i+1): name for i, name in enumerate(class_names)},
            "training_pixels": int(len(X))}


def training_signature_json(raster_path, training_geojson, class_field):
    """Calculate per-class spectral signatures (pixel count, mean and std per band)."""
    import json
    import rasterio
    from rasterio.features import geometry_mask
    from rasterio.warp import transform_geom
    geo = json.loads(training_geojson) if isinstance(training_geojson, str) else training_geojson
    with rasterio.open(raster_path) as src:
        grouped = {}
        for feature in geo.get("features", []):
            props = feature.get("properties") or {}
            label = str(props.get(class_field, "")).strip()
            geom = feature.get("geometry")
            if not label or not geom or geom.get("type") not in ("Polygon", "MultiPolygon"):
                continue
            projected = transform_geom("EPSG:4326", src.crs, geom, precision=-1) if src.crs.to_string() != "EPSG:4326" else geom
            mask = geometry_mask([projected], out_shape=(src.height, src.width), transform=src.transform, invert=True)
            if not np.any(mask):
                continue
            pixels = src.read()[:, mask].T.astype("float64")
            valid = np.all(np.isfinite(pixels), axis=1)
            if src.nodata is not None:
                valid &= np.all(pixels != src.nodata, axis=1)
            pixels = pixels[valid]
            if len(pixels):
                grouped.setdefault(label, []).append(pixels)
        result = {"format": "aGIS-spectral-signatures", "raster": raster_path,
                  "band_count": src.count, "classes": {}}
        for label, arrays in grouped.items():
            data = np.vstack(arrays)
            result["classes"][label] = {
                "pixel_count": int(len(data)),
                "mean": [float(v) for v in data.mean(axis=0)],
                "standard_deviation": [float(v) for v in data.std(axis=0)]
            }
    if not result["classes"]:
        raise ValueError("No training polygon pixels overlap the selected imagery.")
    return json.dumps(result, indent=2)

_TILE_STATS_CACHE = {}


def render_xyz_raster_tile(source_path, z, x, y, renderer, band,
                           red_band, green_band, blue_band, ramp, reverse,
                           class_count, custom_colors, output_path):
    """Render one on-demand 256px XYZ tile from the original raster with Rasterio."""
    import os
    import rasterio
    from rasterio.warp import reproject, Resampling
    from rasterio.transform import from_bounds
    from PIL import Image

    tile_size = 256
    world = 20037508.342789244
    count = 2 ** int(z)
    span = (2.0 * world) / count
    left = -world + int(x) * span
    right = left + span
    top = world - int(y) * span
    bottom = top - span
    dst_transform = from_bounds(left, bottom, right, top, tile_size, tile_size)

    palettes = [
        ["#000000", "#FFFFFF"],
        ["#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725"],
        ["#2850A0", "#1E96BE", "#469650", "#BEAA5A", "#F5F5EB"],
        ["#9E0142", "#D53E4F", "#F46D43", "#ABDDA4", "#3288BD"],
        ["#0D0887", "#7E03A8", "#CC4778", "#F89540", "#F0F921"],
        ["#000080", "#00FFFF", "#00FF00", "#FFFF00", "#800000"],
    ]

    with rasterio.open(source_path) as src:
        if src.crs is None:
            raise ValueError("Raster CRS is missing; XYZ tiles require a defined CRS.")
        # RGB requires three physical bands. For single/two-band rasters, safely
        # render the selected band as grayscale even if the saved style says RGB.
        effective_renderer = int(renderer)
        # A single-band raster is never an RGB source, regardless of a stale
        # saved renderer configuration. Clamp the active band to the real dataset.
        active_band = min(max(int(band), 1), src.count)
        if src.count == 1:
            effective_renderer = 2  # Single Band Gray
        elif effective_renderer == 0 and src.count < 3:
            effective_renderer = 2
        rgb = [int(red_band), int(green_band), int(blue_band)]
        selected = [active_band] if effective_renderer in (1, 2, 3) else rgb
        if any(b < 1 or b > src.count for b in selected):
            raise ValueError("Selected display band is outside the raster band range.")

        arrays = []
        ranges = []
        for bidx in selected:
            dst = np.full((tile_size, tile_size), np.nan, dtype=np.float32)
            reproject(
                source=rasterio.band(src, bidx),
                destination=dst,
                src_transform=src.transform,
                src_crs=src.crs,
                src_nodata=src.nodata,
                dst_transform=dst_transform,
                dst_crs="EPSG:3857",
                dst_nodata=np.nan,
                resampling=Resampling.nearest,
            )
            cache_key = (os.path.abspath(source_path), bidx)
            limits = _TILE_STATS_CACHE.get(cache_key)
            if limits is None:
                stats = src.statistics(bidx, approx=True)
                lo, hi = float(stats.min), float(stats.max)
                if not np.isfinite(lo) or not np.isfinite(hi) or hi <= lo:
                    lo, hi = float(np.nanmin(dst)), float(np.nanmax(dst))
                limits = (lo, hi)
                _TILE_STATS_CACHE[cache_key] = limits
            arrays.append(dst)
            ranges.append(limits)

        valid = np.ones((tile_size, tile_size), dtype=bool)
        for arr in arrays:
            valid &= np.isfinite(arr)

        if effective_renderer == 0:
            channels = []
            for arr, (lo, hi) in zip(arrays, ranges):
                scaled = np.clip((arr - lo) / max(hi - lo, 1e-12), 0, 1)
                channels.append((scaled * 255).astype(np.uint8))
            rgba = np.dstack([channels[0], channels[1], channels[2],
                              valid.astype(np.uint8) * 255])
        else:
            lo, hi = ranges[0]
            norm = np.clip((arrays[0] - lo) / max(hi - lo, 1e-12), 0, 1)
            colors = palettes[int(ramp)] if 0 <= int(ramp) < len(palettes) else palettes[0]
            if int(ramp) == 6 and custom_colors:
                colors = custom_colors
            if reverse:
                colors = list(reversed(colors))
            stops = np.asarray([[int(c[i:i+2], 16) for i in (1, 3, 5)]
                                for c in colors], dtype=np.uint8)
            if effective_renderer == 3:
                # Classified renderer: assign one solid color per class, never interpolate.
                n = max(2, int(class_count))
                class_index = np.minimum(n - 1, np.floor(norm * n).astype(np.int32))
                palette_index = np.minimum(len(stops) - 1,
                    np.floor(class_index * len(stops) / n).astype(np.int32))
                rgb = stops[palette_index]
                rgba = np.dstack([rgb[:, :, 0], rgb[:, :, 1], rgb[:, :, 2],
                                  valid.astype(np.uint8) * 255])
            else:
                positions = np.linspace(0.0, 1.0, len(stops))
                channels = [np.interp(norm, positions, stops[:, k]).astype(np.uint8)
                            for k in range(3)]
                rgba = np.dstack([channels[0], channels[1], channels[2],
                                  valid.astype(np.uint8) * 255])

    os.makedirs(os.path.dirname(output_path), exist_ok=True)
    Image.fromarray(rgba, mode="RGBA").save(output_path, format="PNG")
    return "OK"
