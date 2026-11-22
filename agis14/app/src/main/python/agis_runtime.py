"""Small Python bridge for the first aGIS NumPy integration milestone."""
import platform
import numpy as np


def numpy_status():
    sample = np.array([[1, 2], [3, 4]], dtype=np.float32)
    return (
        f"Python: {platform.python_version()}\n"
        f"NumPy: {np.__version__}\n"
        f"Architecture: {platform.machine()}\n"
        f"Test array: {sample.shape}, dtype={sample.dtype}\n"
        f"Array sum: {float(sample.sum())}"
    )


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
