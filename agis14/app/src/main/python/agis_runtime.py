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
            "bounds": tuple(dataset.bounds),
            "nodata": dataset.nodata,
        }
