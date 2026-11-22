"""Small Python bridge for the first aGIS NumPy integration milestone."""
import platform
import numpy as np


def numpy_status():
    sample = np.array([[1, 2], [3, 4]], dtype=np.float32)
    lines = [
        f"Python: {platform.python_version()}",
        f"NumPy: {np.__version__}",
        f"Architecture: {platform.machine()}",
        f"Test array: {sample.shape}, dtype={sample.dtype}",
        f"Array sum: {float(sample.sum())}",
    ]
    try:
        import rasterio
        lines.extend([
            f"Rasterio: {rasterio.__version__}",
            f"Rasterio GDAL: {rasterio.__gdal_version__}",
        ])
        with rasterio.io.MemoryFile() as memfile:
            with memfile.open(
                driver="GTiff", width=2, height=2, count=1, dtype="uint8"
            ) as dataset:
                dataset.write(np.array([[1, 2], [3, 4]], dtype=np.uint8), 1)
            with memfile.open() as dataset:
                lines.append(f"Raster test: {dataset.read(1).tolist()}")
    except Exception as exc:
        lines.append(f"Rasterio ERROR: {type(exc).__name__}: {exc}")
    return "\\n".join(lines)


def array_calculation(values):
    """Return basic numeric diagnostics for a nested numeric list."""
    array = np.asarray(values, dtype=np.float64)
    return {
        "shape": tuple(array.shape),
        "sum": float(np.sum(array)),
        "mean": float(np.mean(array)),
        "min": float(np.min(array)),
        "max": float(np.max(array)),
    }
