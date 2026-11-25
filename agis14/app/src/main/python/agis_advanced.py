"""Advanced GIS algorithms for aGIS Mobile.

The module intentionally uses the GDAL/OGR, Rasterio and NumPy components
already shipped by aGIS. Operations return GeoJSON, raster files, or tables.
"""
import csv
import heapq
import json
import math
import os
import tempfile
import numpy as np


def _loads(value):
    return json.loads(value) if isinstance(value, str) else (value or {})


def _fc(value):
    obj = _loads(value)
    if obj.get("type") == "Feature":
        return {"type": "FeatureCollection", "features": [obj]}
    if obj.get("type") != "FeatureCollection":
        raise ValueError("Input must be a GeoJSON FeatureCollection.")
    return obj


def _feature(geometry, properties=None, fid=None):
    item = {"type": "Feature", "geometry": geometry, "properties": properties or {}}
    if fid is not None:
        item["id"] = str(fid)
    return item


def _collection(features, crs=None):
    result = {"type": "FeatureCollection", "features": features}
    if crs:
        result["aGIS_crs"] = crs
    return result


def _ogr_geometry(geometry):
    from osgeo import ogr
    return ogr.CreateGeometryFromJson(json.dumps(geometry))


def _point_features(fc):
    result = []
    for feature in fc.get("features", []):
        geom = feature.get("geometry") or {}
        kind = geom.get("type")
        coords = geom.get("coordinates")
        if kind == "Point" and coords:
            result.append((float(coords[0]), float(coords[1]), feature.get("properties") or {}))
        elif kind == "MultiPoint" and coords:
            result.extend((float(p[0]), float(p[1]), feature.get("properties") or {}) for p in coords)
    if not result:
        raise ValueError("The selected layer must contain point or multipoint features.")
    return result


def _save_raster(array, reference, output_path, dtype=None, nodata=None, transform=None):
    import rasterio
    profile = reference.profile.copy()
    profile.update(driver="GTiff", count=1, compress="deflate", tiled=True)
    if dtype:
        profile["dtype"] = dtype
    else:
        profile["dtype"] = str(array.dtype)
    if nodata is not None:
        profile["nodata"] = nodata
    if transform is not None:
        profile["transform"] = transform
    profile["height"], profile["width"] = array.shape
    os.makedirs(os.path.dirname(output_path) or ".", exist_ok=True)
    with rasterio.open(output_path, "w", **profile) as dst:
        dst.write(array.astype(profile["dtype"]), 1)
    return output_path


def _raster_read(path):
    import rasterio
    src = rasterio.open(path)
    data = src.read(1).astype("float64")
    valid = np.isfinite(data)
    if src.nodata is not None:
        valid &= data != src.nodata
    return src, data, valid


def _priority_fill(elevation, valid, return_parent=False):
    """Priority-Flood sink filling plus an acyclic flat-drainage parent tree."""
    h, w = elevation.shape
    if h * w > 1_200_000:
        raise ValueError("Hydrology is limited to 1.2 million cells per run on mobile. Clip the DEM to a smaller study area first.")
    filled = elevation.copy()
    seen = np.zeros((h, w), dtype=bool)
    parent = np.full(h * w, -1, dtype=np.int64)
    heap = []
    for r in range(h):
        for c in (0, w - 1):
            if valid[r, c] and not seen[r, c]:
                seen[r, c] = True
                heapq.heappush(heap, (filled[r, c], r, c))
    for c in range(w):
        for r in (0, h - 1):
            if valid[r, c] and not seen[r, c]:
                seen[r, c] = True
                heapq.heappush(heap, (filled[r, c], r, c))
    offsets = [(-1, -1), (-1, 0), (-1, 1), (0, -1), (0, 1), (1, -1), (1, 0), (1, 1)]
    while heap:
        level, r, c = heapq.heappop(heap)
        for dr, dc in offsets:
            rr, cc = r + dr, c + dc
            if rr < 0 or cc < 0 or rr >= h or cc >= w or seen[rr, cc] or not valid[rr, cc]:
                continue
            seen[rr, cc] = True
            parent[rr * w + cc] = r * w + c
            filled[rr, cc] = max(filled[rr, cc], level)
            heapq.heappush(heap, (filled[rr, cc], rr, cc))
    return (filled, parent) if return_parent else filled


_D8 = [(-1, 0, 64), (-1, 1, 128), (0, 1, 1), (1, 1, 2),
       (1, 0, 4), (1, -1, 8), (0, -1, 16), (-1, -1, 32)]


def _flow_graph(dem, valid, xres, yres, flat_parent=None):
    h, w = dem.shape
    direction = np.zeros((h, w), dtype=np.uint8)
    downstream = np.full((h, w), -1, dtype=np.int64)
    indegree = np.zeros(h * w, dtype=np.int32)
    for r in range(h):
        for c in range(w):
            if not valid[r, c]:
                continue
            best_slope, best_index, best_code = 0.0, -1, 0
            for dr, dc, code in _D8:
                rr, cc = r + dr, c + dc
                if rr < 0 or cc < 0 or rr >= h or cc >= w or not valid[rr, cc]:
                    continue
                distance = math.hypot(dc * xres, dr * yres)
                slope = (dem[r, c] - dem[rr, cc]) / max(distance, 1e-12)
                if slope > best_slope:
                    best_slope = slope
                    best_index = rr * w + cc
                    best_code = code
            # A Priority-Flood parent resolves flat filled areas and closed
            # depressions where a strict downhill neighbour does not exist.
            if best_index < 0 and flat_parent is not None:
                parent_index = int(flat_parent[r * w + c])
                if parent_index >= 0:
                    pr, pc = divmod(parent_index, w)
                    offset_code = {( -1, 0):64, (-1, 1):128, (0, 1):1, (1, 1):2,
                                   (1, 0):4, (1, -1):8, (0, -1):16, (-1, -1):32}
                    code = offset_code.get((pr-r, pc-c), 0)
                    if code:
                        best_index, best_code = parent_index, code
            direction[r, c] = best_code
            downstream[r, c] = best_index
            if best_index >= 0:
                indegree[best_index] += 1
    queue = [i for i in range(h * w) if indegree[i] == 0 and valid.flat[i]]
    heapq.heapify(queue)
    order = []
    while queue:
        index = heapq.heappop(queue)
        order.append(index)
        target = downstream.flat[index]
        if target >= 0:
            indegree[target] -= 1
            if indegree[target] == 0:
                heapq.heappush(queue, int(target))
    return direction, downstream, order


def _flow_accumulation(downstream, topo):
    """Count upstream cells for a single-flow-direction D8 graph."""
    flat = downstream.ravel()
    accumulation = np.zeros(flat.size, dtype="float64")
    for index in topo:
        target = int(flat[index])
        if target >= 0:
            accumulation[target] += accumulation[index] + 1.0
    return accumulation.reshape(downstream.shape)


def hydrology(input_path, output_path, operation="flow accumulation", options=None):
    options = options or {}
    src, data, valid = _raster_read(input_path)
    try:
        if not np.any(valid):
            raise ValueError("The DEM contains no valid elevation cells.")
        operation = operation.strip().lower()
        if operation in ("fill", "fill sinks", "fill depressions"):
            filled = _priority_fill(data, valid)
            nodata = src.nodata if src.nodata is not None else -9999.0
            filled[~valid] = nodata
            _save_raster(filled.astype("float32"), src, output_path, "float32", nodata)
            return {"kind": "raster", "path": output_path, "algorithm": "Priority-Flood sink fill"}
        xres, yres = abs(src.transform.a), abs(src.transform.e)
        filled, flat_parent = _priority_fill(data, valid, return_parent=True)
        direction, downstream, topo = _flow_graph(filled, valid, xres, yres, flat_parent)
        flat_valid = valid.ravel()
        if operation in ("flow direction", "flow direction d8", "d8"):
            result = direction.copy()
            nodata = 255
            result[~valid] = nodata
        elif operation in ("watershed", "basin"):
            from rasterio.warp import transform as transform_coords
            x, y = float(options.get("x", 0)), float(options.get("y", 0))
            if src.crs and src.crs.to_string() != "EPSG:4326":
                tx, ty = transform_coords("EPSG:4326", src.crs, [x], [y])
                x, y = float(tx[0]), float(ty[0])
            row, col = src.index(x, y)
            if row < 0 or col < 0 or row >= data.shape[0] or col >= data.shape[1]:
                raise ValueError("Pour point is outside the DEM extent.")
            seed = row * data.shape[1] + col
            if not flat_valid[seed]:
                raise ValueError("Pour point falls on a NoData DEM cell.")
            reverse = [[] for _ in range(data.size)]
            for index, target in enumerate(downstream.ravel()):
                if target >= 0:
                    reverse[int(target)].append(index)
            selected = np.zeros(data.size, dtype=np.uint8)
            queue = [seed]
            selected[seed] = 1
            while queue:
                current = queue.pop()
                for upstream in reverse[current]:
                    if not selected[upstream]:
                        selected[upstream] = 1
                        queue.append(upstream)
            result = selected.reshape(data.shape)
            nodata = 255
            result[~valid] = nodata
        elif operation in ("stream order", "strahler order"):
            accumulation = _flow_accumulation(downstream, topo).ravel()
            threshold = max(1.0, float(options.get("stream_threshold", 10)))
            # Stream cells are explicitly thresholded; non-stream cells become NoData
            # so they render transparent rather than as a misleading zero-order raster.
            stream_mask = flat_valid & (accumulation >= threshold)
            stream_order = np.zeros(data.size, dtype=np.uint16)
            max_upstream_order = np.zeros(data.size, dtype=np.uint16)
            max_upstream_count = np.zeros(data.size, dtype=np.uint8)
            for index in topo:
                if not stream_mask[index]:
                    continue
                order = 1 if max_upstream_order[index] == 0 else int(max_upstream_order[index])
                if max_upstream_count[index] >= 2:
                    order += 1
                stream_order[index] = order
                target = downstream.flat[index]
                if target >= 0 and stream_mask[target]:
                    if order > max_upstream_order[target]:
                        max_upstream_order[target] = order
                        max_upstream_count[target] = 1
                    elif order == max_upstream_order[target]:
                        max_upstream_count[target] = min(255, int(max_upstream_count[target]) + 1)
            result = stream_order.reshape(data.shape)
            nodata = 65535
            result[~stream_mask.reshape(data.shape)] = nodata
        else:
            accumulation = _flow_accumulation(downstream, topo).ravel()
            result = accumulation.reshape(data.shape).astype("float32")
            nodata = -9999.0
            result[~valid] = nodata
        _save_raster(result, src, output_path, str(result.dtype), nodata)
        return {"kind": "raster", "path": output_path, "algorithm": operation}
    finally:
        src.close()


def distance_analysis(source_path, output_path, operation="distance accumulation",
                      cost_path=None, options=None):
    from osgeo import gdal
    options = options or {}
    if operation.lower() in ("distance accumulation", "euclidean distance", "euclidean"):
        source = gdal.Open(source_path, gdal.GA_ReadOnly)
        if source is None:
            raise ValueError("Cannot open source raster.")
        try:
            source_band = source.GetRasterBand(1)
            values = source_band.ReadAsArray()
            valid = np.isfinite(values)
            source_nodata = source_band.GetNoDataValue()
            if source_nodata is not None:
                valid &= values != source_nodata
            mask = valid & (values != 0)
            if not np.any(mask):
                raise ValueError("Source raster contains no non-zero source cells.")
            memory = gdal.GetDriverByName("MEM").Create(
                "", source.RasterXSize, source.RasterYSize, 1, gdal.GDT_Byte
            )
            memory.SetGeoTransform(source.GetGeoTransform())
            memory.SetProjection(source.GetProjection())
            memory.GetRasterBand(1).WriteArray(mask.astype("uint8"))
            output = gdal.GetDriverByName("GTiff").Create(
                output_path, source.RasterXSize, source.RasterYSize, 1,
                gdal.GDT_Float32, options=["COMPRESS=DEFLATE", "TILED=YES"]
            )
            output.SetGeoTransform(source.GetGeoTransform())
            output.SetProjection(source.GetProjection())
            output_band = output.GetRasterBand(1)
            output_band.SetNoDataValue(-9999.0)
            gdal.ComputeProximity(memory.GetRasterBand(1), output_band,
                                  ["DISTUNITS=GEO", "VALUES=1", "NODATA=-9999"])
            output.FlushCache()
            output = None
            memory = None
            return {"kind": "raster", "path": output_path,
                    "algorithm": "GDAL Euclidean distance accumulation", "units": "map units"}
        finally:
            source = None
    if not cost_path:
        raise ValueError("Cost Distance requires a source raster and a separate friction/cost raster.")
    import rasterio
    src, source_values, source_valid = _raster_read(source_path)
    cost = rasterio.open(cost_path)
    try:
        if src.width != cost.width or src.height != cost.height or src.transform != cost.transform or src.crs != cost.crs:
            raise ValueError("Source and cost rasters must share the same grid and CRS. Resample first.")
        friction = cost.read(1).astype("float64")
        valid = source_valid & np.isfinite(friction)
        if cost.nodata is not None:
            valid &= friction != cost.nodata
        if np.any(friction[valid] < 0):
            raise ValueError("Cost/friction values cannot be negative. Use zero or positive values.")
        friction[~valid] = np.nan
        if src.width * src.height > 500_000:
            raise ValueError("Cost Distance is limited to 500,000 cells per run on mobile. Clip/resample the cost raster first.")
        h, w = source_values.shape
        dist = np.full((h, w), np.inf, dtype="float64")
        heap = []
        seeds = valid & (source_values != 0)
        if not np.any(seeds):
            raise ValueError("Source raster must contain non-zero source cells.")
        for r, col in zip(*np.where(seeds)):
            dist[r, col] = 0.0
            heapq.heappush(heap, (0.0, int(r), int(col)))
        xres, yres = abs(src.transform.a), abs(src.transform.e)
        geographic = bool(src.crs and src.crs.is_geographic)
        while heap:
            current, r, col = heapq.heappop(heap)
            if current != dist[r, col]:
                continue
            if geographic:
                latitude = src.transform.f + (r + 0.5) * src.transform.e
                dx = xres * 111319.49079327358 * max(0.01, math.cos(math.radians(latitude)))
                dy = yres * 111319.49079327358
            else:
                dx, dy = xres, yres
            diagonal = math.hypot(dx, dy)
            offsets = [(-1,0,dy), (1,0,dy), (0,-1,dx), (0,1,dx),
                       (-1,-1,diagonal), (-1,1,diagonal),
                       (1,-1,diagonal), (1,1,diagonal)]
            for dr, dc, length in offsets:
                rr, cc = r + dr, col + dc
                if rr < 0 or cc < 0 or rr >= h or cc >= w or not valid[rr, cc]:
                    continue
                candidate = current + length * (friction[r, col] + friction[rr, cc]) * 0.5
                if candidate < dist[rr, cc]:
                    dist[rr, cc] = candidate
                    heapq.heappush(heap, (candidate, rr, cc))
        dist[~valid | ~np.isfinite(dist)] = -9999.0
        _save_raster(dist.astype("float32"), src, output_path, "float32", -9999.0)
        return {"kind": "raster", "path": output_path, "algorithm": "8-neighbour accumulated cost"}
    finally:
        src.close()
        cost.close()


def interpolation(points_geojson, output_path, method="IDW", field="", options=None):
    import rasterio
    from rasterio.transform import from_origin
    from rasterio.warp import transform
    options = options or {}
    points = _point_features(_fc(points_geojson))
    values = np.asarray([float(p[2].get(field)) for p in points if p[2].get(field) not in (None, "")], dtype="float64")
    points = [p for p in points if p[2].get(field) not in (None, "")]
    if len(points) < 3:
        raise ValueError("Interpolation requires at least three point features with numeric values.")
    if len(points) > 3000:
        raise ValueError("Interpolation is limited to 3,000 sample points on mobile. Filter or aggregate the points first.")
    try:
        xs = np.asarray([p[0] for p in points], dtype="float64")
        ys = np.asarray([p[1] for p in points], dtype="float64")
        values = np.asarray([float(p[2][field]) for p in points], dtype="float64")
    except Exception:
        raise ValueError("The selected interpolation field must contain numeric values.")
    target_crs = options.get("crs", "EPSG:4326")
    input_crs = options.get("input_crs", "EPSG:4326")
    if input_crs != target_crs:
        xs, ys = transform(input_crs, target_crs, xs.tolist(), ys.tolist())
        xs, ys = np.asarray(xs), np.asarray(ys)
    # A sensible default must follow the output CRS units: degrees for geographic
    # coordinates, metres (or native projected units) for projected coordinate systems.
    from rasterio.crs import CRS
    target_definition = CRS.from_user_input(target_crs)
    default_cell_size = 0.0003 if target_definition.is_geographic else 30.0
    cell = max(1e-9, float(options.get("cell_size", default_cell_size)))
    buffer = float(options.get("buffer", cell * 2))
    left, right = float(xs.min()-buffer), float(xs.max()+buffer)
    bottom, top = float(ys.min()-buffer), float(ys.max()+buffer)
    width = max(2, min(4096, int(math.ceil((right-left)/cell))))
    height = max(2, min(4096, int(math.ceil((top-bottom)/cell))))
    if width * height > 1_500_000:
        raise ValueError("Interpolation output is limited to 1.5 million cells on mobile. Increase cell_size or reduce the study extent.")
    if method.lower() in ("kriging", "ordinary kriging") and (len(points) > 500 or width * height > 100_000):
        raise ValueError("Kriging is limited to 500 sample points and 100,000 output cells on mobile.")
    xcoords = left + (np.arange(width) + 0.5) * cell
    ycoords = top - (np.arange(height) + 0.5) * cell
    method = method.lower()
    power = float(options.get("power", 2.0))
    output = np.full((height, width), np.nan, dtype="float32")
    if method in ("kriging", "ordinary kriging"):
        if len(xs) > 500 or width * height > 100_000:
            raise ValueError("Kriging is limited to 500 sample points and 100,000 output cells on mobile.")
        sample_xy = np.column_stack([xs, ys])
        sample_distance = np.hypot(xs[:, None] - xs[None, :], ys[:, None] - ys[None, :])
        sill = float(np.var(values)) or 1.0
        range_v = max(cell, float(options.get("range", max(right-left, top-bottom, cell))))
        covariance = sill * np.exp(-sample_distance / range_v)
        matrix = np.zeros((len(xs)+1, len(xs)+1), dtype="float64")
        matrix[:-1,:-1] = covariance
        matrix[:-1,-1] = 1.0
        matrix[-1,:-1] = 1.0
        matrix_inverse = np.linalg.pinv(matrix)
        for r0 in range(0, height, 4):
            for c0 in range(0, width, 64):
                ytile = ycoords[r0:min(height,r0+4)]
                xtile = xcoords[c0:min(width,c0+64)]
                gy, gx = np.meshgrid(ytile, xtile, indexing="ij")
                grid = np.column_stack([gx.ravel(), gy.ravel()])
                delta = grid[:,None,:] - sample_xy[None,:,:]
                distance = np.sqrt(np.sum(delta*delta, axis=2))
                rhs = sill * np.exp(-distance / range_v)
                rhs = np.vstack([rhs.T, np.ones((1, rhs.shape[0]), dtype="float64")])
                weights = matrix_inverse @ rhs
                estimates = values @ weights[:-1, :]
                output[r0:min(height,r0+4), c0:min(width,c0+64)] = estimates.reshape((len(ytile),len(xtile)))
    else:
        sample_xy = np.column_stack([xs, ys])
        for r0 in range(0, height, 4):
            for c0 in range(0, width, 64):
                ytile = ycoords[r0:min(height,r0+4)]
                xtile = xcoords[c0:min(width,c0+64)]
                gy, gx = np.meshgrid(ytile, xtile, indexing="ij")
                grid = np.column_stack([gx.ravel(), gy.ravel()])
                delta = grid[:,None,:] - sample_xy[None,:,:]
                d2 = np.sum(delta*delta, axis=2)
                nearest = np.argmin(d2, axis=1)
                if method in ("nearest", "nearest neighbor"):
                    vals = values[nearest]
                else:
                    exact = d2 < 1e-20
                    weights = 1.0 / np.maximum(d2, 1e-20) ** (power/2.0)
                    vals = (weights @ values) / np.maximum(weights.sum(axis=1), 1e-30)
                    rows = np.where(exact.any(axis=1))[0]
                    if len(rows):
                        vals[rows] = values[nearest[rows]]
                output[r0:min(height,r0+4), c0:min(width,c0+64)] = vals.reshape((len(ytile),len(xtile)))
    transform_affine = from_origin(left, top, (right-left)/width, (top-bottom)/height)
    profile = {"driver":"GTiff","height":height,"width":width,"count":1,"dtype":"float32",
               "crs":target_crs,"transform":transform_affine,"nodata":-9999.0,"compress":"deflate"}
    with rasterio.open(output_path,"w",**profile) as dst:
        dst.write(np.nan_to_num(output,nan=-9999.0),1)
        dst.set_band_description(1, method.upper()+"_"+field)
    return {"kind":"raster","path":output_path,"method":method,"points":len(points)}



def focal_block(input_path, output_path, stat="mean", window=3, block=False):
    import rasterio
    src, data, valid = _raster_read(input_path)
    try:
        size = max(1, int(window))
        if size % 2 == 0:
            size += 1
        if size > 51:
            raise ValueError("Window size must be 1–51.")
        if stat not in ("mean", "sum", "min", "max", "std"):
            raise ValueError("Supported focal/block statistics: mean, sum, min, max, std.")
        if block:
            h = data.shape[0] // size
            w = data.shape[1] // size
            if not h or not w:
                raise ValueError("Block size is larger than the raster.")
            crop = data[:h*size, :w*size].reshape(h,size,w,size).transpose(0,2,1,3)
            mask = valid[:h*size, :w*size].reshape(h,size,w,size).transpose(0,2,1,3)
            masked = np.where(mask, crop, np.nan)
            if stat == "sum": result = np.nansum(masked, axis=(2,3))
            elif stat == "min": result = np.nanmin(masked, axis=(2,3))
            elif stat == "max": result = np.nanmax(masked, axis=(2,3))
            elif stat == "std": result = np.nanstd(masked, axis=(2,3))
            else: result = np.nanmean(masked, axis=(2,3))
            transform = src.transform * rasterio.Affine.scale(size, size)
            out = np.nan_to_num(result, nan=-9999.0).astype("float32")
            _save_raster(out, src, output_path, "float32", -9999.0, transform)
        else:
            pad = size // 2
            padded = np.pad(np.where(valid,data,np.nan), pad, mode="edge")
            result = np.full(data.shape, np.nan, dtype="float32")
            for dr in range(size):
                for dc in range(size):
                    window_data = padded[dr:dr+data.shape[0], dc:dc+data.shape[1]]
                    if stat == "sum": value = np.nan_to_num(window_data, nan=0.0)
                    elif stat == "min": value = window_data
                    elif stat == "max": value = window_data
                    elif stat == "std": value = window_data
                    else: value = window_data
                    if dr == 0 and dc == 0:
                        accumulator = value.copy() if stat in ("min","max") else np.zeros(data.shape,dtype="float64")
                        if stat == "sum": accumulator += value
                        elif stat in ("min","max"): pass
                        else: accumulator += np.nan_to_num(value,nan=0.0)
                        count = np.isfinite(value).astype("uint16")
                        sumsq = np.nan_to_num(value,nan=0.0)**2
                    else:
                        if stat == "min": accumulator = np.fmin(accumulator, value)
                        elif stat == "max": accumulator = np.fmax(accumulator, value)
                        else: accumulator += np.nan_to_num(value,nan=0.0)
                        count += np.isfinite(value).astype("uint16")
                        sumsq += np.nan_to_num(value,nan=0.0)**2
            if stat in ("mean", "majority"): result = accumulator / np.maximum(count,1)
            elif stat == "std":
                mean = accumulator / np.maximum(count,1)
                result = np.sqrt(np.maximum(0.0, sumsq/np.maximum(count,1)-mean*mean))
            elif stat == "sum": result = accumulator
            else: result = accumulator
            result[count == 0] = np.nan
            _save_raster(np.nan_to_num(result,nan=-9999.0).astype("float32"), src, output_path, "float32", -9999.0)
        return {"kind":"raster","path":output_path,"statistic":stat,"window":size,"block":block}
    finally:
        src.close()


def zonal_statistics(raster_path, polygons_geojson, zone_field="", options=None):
    import rasterio
    from rasterio.features import geometry_mask
    from rasterio.warp import transform_geom
    options = options or {}
    rows = []
    with rasterio.open(raster_path) as src:
        data = src.read(1).astype("float64")
        for index, feature in enumerate(_fc(polygons_geojson).get("features", [])):
            geom = feature.get("geometry")
            if not geom:
                continue
            input_crs = options.get("input_crs", "EPSG:4326")
            projected = transform_geom(input_crs, src.crs, geom, precision=-1) if src.crs and str(src.crs) != input_crs else geom
            mask = geometry_mask([projected], out_shape=(src.height,src.width), transform=src.transform, invert=True)
            mask &= np.isfinite(data)
            if src.nodata is not None:
                mask &= data != src.nodata
            values = data[mask]
            props = feature.get("properties") or {}
            row = {"zone_id": props.get(zone_field, index+1) if zone_field else index+1,
                   "count": int(values.size)}
            if values.size:
                row.update({"minimum":float(values.min()),"maximum":float(values.max()),
                            "mean":float(values.mean()),"sum":float(values.sum()),
                            "std":float(values.std()),"median":float(np.median(values))})
            else:
                row.update({k:None for k in ("minimum","maximum","mean","sum","std","median")})
            rows.append(row)
    if not rows:
        raise ValueError("No polygon features found in the zone layer.")
    return {"kind":"table","title":"Zonal Statistics","rows":rows}


def viewshed(input_path, output_path, options=None):
    from osgeo import gdal, ogr, osr
    options = options or {}
    src = gdal.Open(input_path, gdal.GA_ReadOnly)
    if src is None:
        raise ValueError("Cannot open elevation raster.")
    band = src.GetRasterBand(1)
    srs_text = src.GetProjection()
    px, py = float(options.get("x",0)), float(options.get("y",0))
    try:
        if srs_text:
            geographic = osr.SpatialReference()
            geographic.ImportFromEPSG(4326)
            raster_srs = osr.SpatialReference()
            raster_srs.ImportFromWkt(srs_text)
            geographic.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
            raster_srs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
            if not raster_srs.IsSame(geographic):
                coordinate_transform = osr.CoordinateTransformation(geographic, raster_srs)
                point = ogr.Geometry(ogr.wkbPoint)
                point.AddPoint(px, py)
                point.Transform(coordinate_transform)
                px, py = point.GetX(), point.GetY()
        result = gdal.ViewshedGenerate(band, "GTiff", output_path, ["COMPRESS=DEFLATE"],
            px, py, float(options.get("observer_height",1.7)),
            float(options.get("target_height",0.0)), 1, 0, 0, -9999,
            0.85714, gdal.GVM_Edge, float(options.get("max_distance",0.0)))
        if result is None:
            raise RuntimeError("GDAL ViewshedGenerate returned no result. Check observer coordinates and GDAL viewshed support.")
        result.FlushCache()
        result = None; src = None
        return {"kind":"raster","path":output_path,"algorithm":"GDAL viewshed"}
    except AttributeError:
        src = None
        raise RuntimeError("This GDAL build does not expose ViewshedGenerate. Update the GDAL native/runtime package.")


def line_of_sight(input_path, options=None):
    import rasterio
    from rasterio.sample import sample_gen
    options = options or {}
    start = (float(options["start_x"]), float(options["start_y"]))
    end = (float(options["end_x"]), float(options["end_y"]))
    observer_h = float(options.get("observer_height",1.7))
    target_h = float(options.get("target_height",1.7))
    samples = max(100, int(options.get("samples",500)))
    with rasterio.open(input_path) as src:
        if src.crs is None:
            raise ValueError("Line of Sight requires a DEM with a defined CRS.")
        xy = [(start[0]+(end[0]-start[0])*i/(samples-1),
               start[1]+(end[1]-start[1])*i/(samples-1)) for i in range(samples)]
        coords = xy
        if src.crs and src.crs.to_string() != "EPSG:4326":
            from rasterio.warp import transform
            xx, yy = transform("EPSG:4326", src.crs, [p[0] for p in xy], [p[1] for p in xy])
            coords = list(zip(xx,yy))
        elevations = np.asarray([v[0] for v in src.sample(coords)],dtype="float64")
        if src.nodata is not None:
            elevations[elevations==src.nodata]=np.nan
        if not np.isfinite(elevations[0]) or not np.isfinite(elevations[-1]):
            raise ValueError("Line of Sight start and end locations must fall on valid DEM cells.")
        if not np.all(np.isfinite(elevations)):
            raise ValueError("Line of Sight crosses NoData terrain; fill or interpolate the DEM gap before analysis.")
        line_distance = np.linspace(0,1,samples)
        terrain = elevations
        ground_start = terrain[0]+observer_h
        ground_end = terrain[-1]+target_h
        ray = ground_start+(ground_end-ground_start)*line_distance
        visible = True
        for i in range(1,samples-1):
            if np.isfinite(terrain[i]) and terrain[i] > ray[i]:
                visible = False
                break
    return {"kind":"table","title":"Line of Sight","rows":[{"visible":visible,"samples":samples,
            "start_elevation":float(terrain[0]),"end_elevation":float(terrain[-1]),
            "observer_height":observer_h,"target_height":target_h}]}


def spatial_statistics(geojson, tool, field, options=None):
    options = options or {}
    fc = _fc(geojson)
    features = fc.get("features", [])
    if len(features) < 3:
        raise ValueError("Spatial statistics requires at least three features.")
    if len(features) > 2000:
        raise ValueError("Spatial statistics is limited to 2,000 features on mobile because spatial weights require an N by N matrix.")
    values = np.asarray([float((f.get("properties") or {}).get(field)) for f in features],dtype="float64")
    if not np.all(np.isfinite(values)):
        raise ValueError("The selected analysis field must be numeric and populated for every feature.")
    geoms = [_ogr_geometry(f["geometry"]) for f in features]
    centers = []
    for g in geoms:
        c = g.Centroid()
        centers.append((c.GetX(),c.GetY()))
    n = len(values)
    center_array = np.asarray(centers, dtype="float64")
    input_crs = options.get("input_crs", fc.get("aGIS_crs", "EPSG:4326"))
    if _is_geographic_crs(input_crs):
        radians = np.radians(center_array)
        lon = radians[:, 0][:, None]
        lat = radians[:, 1][:, None]
        dlat = lat.T - lat
        dlon = lon.T - lon
        hav = np.sin(dlat/2.0)**2 + np.cos(lat)*np.cos(lat.T)*np.sin(dlon/2.0)**2
        dist = 6371008.8 * 2.0 * np.arcsin(np.sqrt(np.clip(hav, 0.0, 1.0)))
    else:
        dist = np.sqrt(((center_array[:,None,:]-center_array[None,:,:])**2).sum(axis=2))
    weights = np.zeros((n,n),dtype="float64")
    mode = str(options.get("weights","queen")).lower()
    if mode == "distance":
        positive = dist[dist>0]
        threshold = float(options.get("threshold",np.median(positive) if len(positive) else 1))
        weights = ((dist>0)&(dist<=threshold)).astype("float64")
    else:
        for i in range(n):
            for j in range(i+1,n):
                if geoms[i].Intersects(geoms[j]):
                    weights[i,j]=weights[j,i]=1.0
        if not np.any(weights):
            for i in range(n):
                nn = np.argsort(dist[i])[1:min(5,n)]
                weights[i,nn]=1.0
    # Keep the original binary weights for statistics whose formula uses S0 and
    # sum(w_ij^2). A row-standardised copy is used for spatial lags/local regression.
    binary_weights = weights.copy()
    weights = binary_weights / np.maximum(binary_weights.sum(axis=1,keepdims=True),1.0)
    mean = float(values.mean())
    z = values-mean
    variance = float(np.sum(z*z)/n)
    if variance == 0:
        raise ValueError("The analysis field has no variation.")
    tool = tool.lower()
    if tool in ("global moran's i","global moran i","moran's i","morans i"):
        s0 = float(binary_weights.sum())
        if s0 <= 0:
            raise ValueError("No spatial neighbours were found for Global Moran's I.")
        statistic = float(n/s0 * np.sum(binary_weights*(z[:,None]*z[None,:])) / np.sum(z*z))
        expected = -1.0/(n-1)
        result = [{"statistic":"Global Moran's I","value":statistic,"expected_under_null":expected,
                   "features":n,"spatial_weights":mode}]
    elif tool in ("getis-ord gi*","getis ord gi*","gi*"):
        # Standardized Getis-Ord Gi* z-score for each feature.
        vals = np.asarray(values)
        s = float(vals.std())
        result = []
        for i in range(n):
            # Getis-Ord Gi* includes the feature itself and uses the unstandardised
            # binary neighbourhood weights in its expectation and variance.
            wi = binary_weights[i].copy()
            wi[i] = 1.0
            sw = float(wi.sum())
            sw2 = float(np.sum(wi*wi))
            numerator = float(np.dot(wi,vals)-mean*sw)
            denom = s*math.sqrt(max(1e-20,(n*sw2-sw*sw)/(n-1)))
            z_score = numerator/denom if denom else 0.0
            p_value = math.erfc(abs(z_score)/math.sqrt(2.0))
            cluster = "Hot spot" if z_score >= 1.96 else ("Cold spot" if z_score <= -1.96 else "Not significant")
            result.append({"feature_id":features[i].get("id",i+1),"Gi_star_z":z_score,
                           "p_value_approx":p_value,"cluster_95":cluster})
    elif tool in ("local moran's i","local moran i","local morans i"):
        result = []
        m2 = float(np.sum(z*z)/n)
        local = (z/m2) * (weights @ z)
        for i,v in enumerate(local):
            result.append({"feature_id":features[i].get("id",i+1),"local_moran_i":float(v),
                           "lagged_z":float(weights[i]@z)})
    elif tool in ("ols","ordinary least squares"):
        fields = [s.strip() for s in str(options.get("predictors","")).split(",") if s.strip()]
        if not fields:
            fields = [k for k,v in (features[0].get("properties") or {}).items()
                      if k != field and str(v).replace(".","",1).replace("-","",1).isdigit()]
        if not fields:
            raise ValueError("OLS requires one or more numeric predictor field names.")
        X = np.column_stack([np.ones(n)] + [np.asarray([float((f.get("properties") or {})[k]) for f in features]) for k in fields])
        beta = np.linalg.lstsq(X,values,rcond=None)[0]
        pred = X@beta
        residual = values-pred
        r2 = 1-float(np.sum(residual**2))/max(float(np.sum(z*z)),1e-20)
        dof=max(1,n-X.shape[1])
        covariance=np.linalg.pinv(X.T@X)*(float(np.sum(residual**2))/dof)
        result=[{"statistic":"OLS","dependent":field,"predictors":fields,"r_squared":r2,
                 "adjusted_r_squared":1-(1-r2)*(n-1)/dof,
                 "coefficients":{("Intercept" if i==0 else fields[i-1]):float(v) for i,v in enumerate(beta)},
                 "standard_errors":[float(v) for v in np.sqrt(np.maximum(0,np.diag(covariance)))],
                 "observations":n}]
    elif tool in ("gwr","geographically weighted regression"):
        fields = [s.strip() for s in str(options.get("predictors","")).split(",") if s.strip()]
        if not fields:
            raise ValueError("GWR requires numeric predictor field names (comma-separated).")
        X = np.column_stack([np.ones(n)] + [np.asarray([float((f.get("properties") or {})[k]) for f in features]) for k in fields])
        bandwidth = float(options.get("bandwidth",np.median(dist[dist>0])*2 if np.any(dist>0) else 1))
        if bandwidth<=0: raise ValueError("GWR bandwidth must be positive.")
        predictions=[]
        for i in range(n):
            w=np.exp(-0.5*(dist[i]/bandwidth)**2)
            sw=np.sqrt(w)
            beta=np.linalg.lstsq(X*sw[:,None],values*sw,rcond=None)[0]
            predictions.append({"feature_id":features[i].get("id",i+1),
                                "local_intercept":float(beta[0]),
                                "local_coefficients":{fields[j]:float(beta[j+1]) for j in range(len(fields))}})
        result=predictions
    else:
        raise ValueError("Unknown spatial statistics tool.")
    return {"kind":"table","title":tool,"rows":result}


def forest_feature_classification(geojson, target_field, predictor_fields):
    fc = _fc(geojson)
    fs = fc.get("features", [])
    if len(fs)<8: raise ValueError("Forest-based classification requires at least 8 training features.")
    fields=[x.strip() for x in predictor_fields.split(",") if x.strip()]
    if not fields: raise ValueError("Enter numeric predictor fields separated by commas.")
    X=np.asarray([[float((f.get("properties") or {})[k]) for k in fields] for f in fs],dtype="float64")
    labels=[str((f.get("properties") or {}).get(target_field,"")) for f in fs]
    if any(not x for x in labels): raise ValueError("Target class field has empty values.")
    classes=sorted(set(labels)); y=np.asarray([classes.index(x) for x in labels],dtype="int32")
    rng=np.random.default_rng(17); trees=[]; mtry=max(1,int(math.sqrt(len(fields))))
    def build(x,t,depth):
        counts=np.bincount(t,minlength=len(classes)); pred=int(np.argmax(counts))
        if depth>=7 or len(t)<8 or np.count_nonzero(counts)<2: return (pred,)
        parent=1-float(np.sum((counts/len(t))**2)); best=None; gain_best=0
        for j in rng.choice(x.shape[1],mtry,replace=False):
            lo,hi=float(x[:,j].min()),float(x[:,j].max())
            if hi<=lo: continue
            for cut in rng.choice(x[:,j],min(12,len(t)),replace=False):
                left=x[:,j]<=cut; right=~left
                if left.sum()<3 or right.sum()<3: continue
                def gini(part):
                    p=np.bincount(part,minlength=len(classes))/len(part)
                    return 1-float(np.sum(p*p))
                gain=parent-(left.sum()*gini(t[left])+right.sum()*gini(t[right]))/len(t)
                if gain>gain_best: gain_best=gain; best=(int(j),float(cut),left,right)
        if best is None:return (pred,)
        j,cut,left,right=best
        return (j,cut,build(x[left],t[left],depth+1),build(x[right],t[right],depth+1))
    for _ in range(24):
        ix=rng.integers(0,len(X),len(X)); trees.append(build(X[ix],y[ix],0))
    def predict(row):
        votes=np.zeros(len(classes),dtype="int32")
        def walk(node):
            if len(node)==1:return node[0]
            return walk(node[2]) if row[node[0]]<=node[1] else walk(node[3])
        for tree in trees:votes[walk(tree)]+=1
        return int(np.argmax(votes))
    out=[]
    for i,f in enumerate(fs):
        feature=json.loads(json.dumps(f))
        feature.setdefault("properties",{})["RF_PRED"]=classes[predict(X[i])]
        out.append(feature)
    return {"kind":"vector","geojson":_collection(out,fc.get("aGIS_crs")),
            "model":"NumPy CART Random Forest","trees":len(trees),"classes":classes}


def _is_geographic_crs(crs):
    try:
        from rasterio.crs import CRS
        return bool(CRS.from_user_input(crs).is_geographic)
    except Exception:
        return str(crs).upper() in ("EPSG:4326", "OGC:CRS84")


def _network_graph(network, cost_field="", crs="EPSG:4326"):
    fs = _fc(network).get("features", [])
    nodes = {}
    coords = []
    adjacency = []

    def node_index(x, y):
        key = (round(float(x), 7), round(float(y), 7))
        if key not in nodes:
            nodes[key] = len(coords)
            coords.append((float(x), float(y)))
            adjacency.append([])
        return nodes[key]

    for feature in fs:
        geom = feature.get("geometry") or {}
        kind = geom.get("type")
        raw = geom.get("coordinates") or []
        lines = [raw] if kind == "LineString" else raw if kind == "MultiLineString" else []
        attrs = feature.get("properties") or {}
        for line in lines:
            if len(line) < 2:
                continue
            ids = [node_index(point[0], point[1]) for point in line]
            segment_lengths = []
            for i in range(len(ids)-1):
                first = coords[ids[i]]
                second = coords[ids[i+1]]
                if _is_geographic_crs(crs):
                    lon1, lat1 = map(math.radians, first)
                    lon2, lat2 = map(math.radians, second)
                    dlat, dlon = lat2-lat1, lon2-lon1
                    hav = math.sin(dlat/2)**2 + math.cos(lat1)*math.cos(lat2)*math.sin(dlon/2)**2
                    length = 6371008.8 * 2 * math.asin(min(1.0, math.sqrt(max(0.0, hav))))
                else:
                    length = math.hypot(first[0]-second[0], first[1]-second[1])
                segment_lengths.append(length)
            total_length = sum(segment_lengths)
            edge_impedance = None
            if cost_field:
                raw_cost = attrs.get(cost_field)
                if raw_cost in (None, ""):
                    raise ValueError("Network cost field is missing or empty: " + cost_field)
                edge_impedance = float(raw_cost)
                if edge_impedance < 0:
                    raise ValueError("Network impedance values cannot be negative.")
            for i, length in enumerate(segment_lengths):
                if cost_field:
                    cost = edge_impedance * length / max(total_length, 1e-12)
                else:
                    cost = length
                first_node, second_node = ids[i], ids[i+1]
                adjacency[first_node].append((second_node, cost))
                adjacency[second_node].append((first_node, cost))
    if not coords:
        raise ValueError("Network Analyst requires a LineString or MultiLineString layer.")
    return coords, adjacency


def _snap(coords,xy,crs="EPSG:4326"):
    """Snap to the nearest network vertex using CRS-aware horizontal distance."""
    if _is_geographic_crs(crs):
        lon,lat=map(math.radians,(float(xy[0]),float(xy[1])))
        def distance(i):
            x,y=map(math.radians,coords[i])
            dlat=y-lat;dlon=x-lon
            hav=math.sin(dlat/2)**2+math.cos(lat)*math.cos(y)*math.sin(dlon/2)**2
            return 6371008.8*2*math.asin(min(1.0,math.sqrt(max(0.0,hav))))
        return min(range(len(coords)),key=distance)
    return min(range(len(coords)),key=lambda i:(coords[i][0]-xy[0])**2+(coords[i][1]-xy[1])**2)


def _transform_xy(x,y,source_crs,target_crs):
    """Transform one XY pair with traditional GIS x/y axis order."""
    if not source_crs or not target_crs or str(source_crs).upper()==str(target_crs).upper():
        return float(x),float(y)
    from rasterio.warp import transform
    xs,ys=transform(source_crs,target_crs,[float(x)],[float(y)])
    return float(xs[0]),float(ys[0])


def _points_in_network_crs(points_geojson,source_crs,target_crs):
    fc=_fc(points_geojson)
    source=source_crs or fc.get("aGIS_crs") or target_crs
    return [(*_transform_xy(x,y,source,target_crs),props)
            for x,y,props in _point_features(fc)]


def _dijkstra(coords,adj,source):
    dist=[float("inf")]*len(coords); prev=[-1]*len(coords)
    dist[source]=0; heap=[(0.0,source)]
    while heap:
        d,u=heapq.heappop(heap)
        if d!=dist[u]:continue
        for v,cost in adj[u]:
            nd=d+cost
            if nd<dist[v]:
                dist[v]=nd;prev[v]=u;heapq.heappush(heap,(nd,v))
    return dist,prev


def _path(prev,target):
    result=[]; current=target
    while current>=0:
        result.append(current);current=prev[current]
    return result[::-1]


def network_analysis(network, points_geojson=None, tool="route", options=None):
    options = options or {}
    cost_field = str(options.get("cost_field", ""))
    network_crs = options.get("network_crs", "EPSG:4326")
    coords, adjacency = _network_graph(network, cost_field, network_crs)
    if len(coords) > 50000:
        raise ValueError("Network analysis is limited to 50,000 junctions on mobile. Simplify the network first.")
    tool = tool.lower()
    # Coordinate parameters are entered as longitude/latitude; point input layers
    # are transformed from their own CRS onto the network's coordinate system.
    if tool in ("route", "shortest path"):
        start = _transform_xy(options["start_x"], options["start_y"], "EPSG:4326", network_crs)
        end = _transform_xy(options["end_x"], options["end_y"], "EPSG:4326", network_crs)
        origin, destination = _snap(coords, start, network_crs), _snap(coords, end, network_crs)
        distances, previous = _dijkstra(coords, adjacency, origin)
        path = _path(previous, destination)
        if not path or not math.isfinite(distances[destination]):
            raise ValueError("No connected route found between the selected locations.")
        line = [list(coords[i]) for i in path]
        return {"kind":"vector","geojson":_collection([_feature(
            {"type":"LineString","coordinates":line},
            {"cost":distances[destination],"network":"shortest path"})])}
    if tool in ("closest facility", "closest facility analysis"):
        if not points_geojson:
            raise ValueError("Select a point facility layer.")
        targets = _points_in_network_crs(points_geojson, options.get("second_input_crs"), network_crs)
        start = _transform_xy(options["start_x"], options["start_y"], "EPSG:4326", network_crs)
        origin = _snap(coords, start, network_crs)
        distances, previous = _dijkstra(coords, adjacency, origin)
        best = None
        for x, y, props in targets:
            node = _snap(coords, (x, y), network_crs)
            if best is None or distances[node] < best[0]:
                best = (distances[node], node, props)
        if best is None or not math.isfinite(best[0]):
            raise ValueError("No reachable facility found.")
        path = _path(previous, best[1])
        return {"kind":"vector","geojson":_collection([_feature(
            {"type":"LineString","coordinates":[list(coords[i]) for i in path]},
            {"cost":best[0],"facility":json.dumps(best[2])})])}
    if tool in ("service area", "service area analysis"):
        start = _transform_xy(options["start_x"], options["start_y"], "EPSG:4326", network_crs)
        limit = float(options.get("max_cost", 1000))
        if limit < 0:
            raise ValueError("Service-area cost threshold cannot be negative.")
        origin = _snap(coords, start, network_crs)
        distances, _ = _dijkstra(coords, adjacency, origin)
        features = []
        for u, edges in enumerate(adjacency):
            for v, _ in edges:
                if u < v and distances[u] <= limit and distances[v] <= limit:
                    features.append(_feature(
                        {"type":"LineString","coordinates":[list(coords[u]),list(coords[v])]},
                        {"from_cost":distances[u],"to_cost":distances[v]}))
        return {"kind":"vector","geojson":_collection(features),
                "summary":{"reachable_nodes":sum(math.isfinite(d) and d<=limit for d in distances)}}
    if tool in ("od cost matrix", "od matrix"):
        points = _points_in_network_crs(points_geojson or network,
                                        options.get("second_input_crs") if points_geojson else network_crs,
                                        network_crs)
        if len(points) > 100:
            raise ValueError("OD Cost Matrix is limited to 100 points per run on mobile.")
        point_nodes = [_snap(coords, (x, y), network_crs) for x, y, _ in points]
        rows = []
        for i, source_node in enumerate(point_nodes):
            distances, _ = _dijkstra(coords, adjacency, source_node)
            for j, destination_node in enumerate(point_nodes):
                value = distances[destination_node]
                rows.append({"origin_id":i+1,"destination_id":j+1,
                             "network_cost":value if math.isfinite(value) else None})
        return {"kind":"table","title":"OD Cost Matrix","rows":rows}
    if tool in ("location-allocation", "location allocation"):
        if not points_geojson:
            raise ValueError("Select a demand point layer.")
        demands = _points_in_network_crs(points_geojson, options.get("second_input_crs"), network_crs)
        if len(demands) > 250:
            raise ValueError("Location-Allocation is limited to 250 demand points per run on mobile.")
        facility_text = str(options.get("facilities", ""))
        facilities = []
        for item in facility_text.split("|"):
            if not item.strip():
                continue
            xy = [float(v.strip()) for v in item.split(",")]
            if len(xy) == 2:
                facilities.append((xy[0], xy[1]))
        if not facilities:
            raise ValueError("Enter facility coordinates as x,y|x,y in the parameters.")
        if len(facilities) > 100:
            raise ValueError("Location-Allocation is limited to 100 candidate facilities on mobile.")
        facilities = [_transform_xy(x, y, "EPSG:4326", network_crs) for x, y in facilities]
        facility_nodes = [_snap(coords, facility, network_crs) for facility in facilities]
        demand_nodes = [_snap(coords, demand[:2], network_crs) for demand in demands]
        facility_distances = []
        for node in facility_nodes:
            distances, _ = _dijkstra(coords, adjacency, node)
            facility_distances.append(distances)
        facility_count = max(1, min(len(facilities), int(options.get("facility_count", 1))))
        selected = []
        remaining = list(range(len(demands)))
        while len(selected) < facility_count and remaining:
            best = None
            for candidate in range(len(facilities)):
                if candidate in selected:
                    continue
                chosen = selected + [candidate]
                total = 0.0
                for demand_index in remaining:
                    demand_node = demand_nodes[demand_index]
                    total += min(facility_distances[j][demand_node] for j in chosen)
                if best is None or total < best[0]:
                    best = (total, candidate)
            if best is None:
                break
            selected.append(best[1])
        rows = []
        for index, (_, _, props) in enumerate(demands):
            costs = [(facility_distances[j][demand_nodes[index]], j) for j in selected]
            cost, chosen = min(costs)
            rows.append({"demand_id":index+1,"allocated_facility":chosen+1,
                         "network_cost":cost if math.isfinite(cost) else None})
        return {"kind":"table","title":"Location Allocation","rows":rows,
                "selected_facilities":[j+1 for j in selected]}
    raise ValueError("Unknown Network Analyst tool.")


def _shortest_cost(coords,adj,start,end):
    a,b=_snap(coords,start),_snap(coords,end)
    dist,_=_dijkstra(coords,adj,a)
    return dist[b]


def _vector_management(geojson, tool, options=None):
    from osgeo import ogr, osr
    options=options or {}
    fc=_fc(geojson);out=[]
    tool=tool.lower()
    for idx,feature in enumerate(fc.get("features",[])):
        geom=_ogr_geometry(feature.get("geometry"))
        if geom is None:continue
        if tool=="repair geometry":
            if hasattr(geom,"MakeValid"):geom=geom.MakeValid()
            if geom is None:continue
        elif tool in ("feature to point","feature-to-point"):
            p=geom.PointOnSurface() if hasattr(geom,"PointOnSurface") else geom.Centroid()
            geom=p
        elif tool in ("feature to polygon","feature-to-polygon"):
            if geom.GetGeometryName().upper() not in ("LINESTRING","MULTILINESTRING","MULTILINESTRING Z"):
                continue
        if geom is not None:
            out.append(_feature(json.loads(geom.ExportToJson()),feature.get("properties") or {},feature.get("id",idx+1)))
    if tool in ("feature to polygon","feature-to-polygon"):
        coll=ogr.Geometry(ogr.wkbMultiLineString)
        for feature in fc.get("features",[]):
            geom=_ogr_geometry(feature.get("geometry"))
            if geom is None:
                continue
            kind=geom.GetGeometryName().upper()
            if kind=="LINESTRING":
                coll.AddGeometry(geom)
            elif kind=="MULTILINESTRING":
                for part_index in range(geom.GetGeometryCount()):
                    coll.AddGeometry(geom.GetGeometryRef(part_index))
        polygonized=coll.Polygonize()
        out=[]
        if polygonized:
            for i in range(polygonized.GetGeometryCount()):
                g=polygonized.GetGeometryRef(i)
                out.append(_feature(json.loads(g.ExportToJson()),{"source":"polygonized lines"},i+1))
    return {"kind":"vector","geojson":_collection(out,fc.get("aGIS_crs"))}


def _make_tin(geojson, field=""):
    from osgeo import ogr
    fc = _fc(geojson)
    multipoint = ogr.Geometry(ogr.wkbMultiPoint25D)
    point_count = 0
    for feature in fc.get("features", []):
        geom = feature.get("geometry") or {}
        if geom.get("type") != "Point":
            continue
        coords = geom.get("coordinates") or []
        if len(coords) < 2:
            continue
        props = feature.get("properties") or {}
        if len(coords) >= 3:
            z = float(coords[2])
        elif field and props.get(field) not in (None, ""):
            z = float(props[field])
        else:
            raise ValueError("Create TIN requires Z coordinates or a numeric elevation field.")
        point = ogr.Geometry(ogr.wkbPoint25D)
        point.AddPoint(float(coords[0]), float(coords[1]), z)
        multipoint.AddGeometry(point)
        point_count += 1
    if point_count < 3:
        raise ValueError("TIN requires at least three point samples.")
    triangles = multipoint.DelaunayTriangulation(0.0, False)
    if triangles is None:
        raise ValueError("GDAL could not triangulate the points. Check for collinear or duplicate XY points.")
    out = []
    for i in range(triangles.GetGeometryCount()):
        geom = triangles.GetGeometryRef(i)
        out.append(_feature(json.loads(geom.ExportToJson()), {"triangle_id": i+1}, i+1))
    return {"kind":"vector","geojson":_collection(out,fc.get("aGIS_crs")),
            "crs":fc.get("aGIS_crs","EPSG:4326"),"triangles":len(out),"points":point_count}


def raster_to_point(input_path, maximum=100000):
    import rasterio
    from rasterio.warp import transform
    with rasterio.open(input_path) as src:
        if src.crs is None:
            raise ValueError("Raster To Point requires a raster with a defined coordinate reference system.")
        data=src.read(1)
        valid=np.isfinite(data)
        if src.nodata is not None:valid &= data!=src.nodata
        positions=np.argwhere(valid)
        maximum=max(1,int(maximum))
        if len(positions)>maximum:
            stride=int(math.ceil(len(positions)/maximum));positions=positions[::stride]
        xy=[src.transform*(int(c)+0.5,int(r)+0.5) for r,c in positions]
        if src.crs and src.crs.to_string() != "EPSG:4326" and xy:
            xx,yy=transform(src.crs,"EPSG:4326",[p[0] for p in xy],[p[1] for p in xy])
            xy=list(zip(xx,yy))
        features=[]
        for i,((r,c),(x,y)) in enumerate(zip(positions,xy)):
            features.append(_feature({"type":"Point","coordinates":[float(x),float(y)]},
                                     {"value":float(data[r,c])},i+1))
        return {"kind":"vector","geojson":_collection(features),"crs":"EPSG:4326","point_count":len(features)}


def raster_to_polyline(input_path, output_path, interval=10.0):
    from osgeo import gdal, ogr, osr
    src=gdal.Open(input_path,gdal.GA_ReadOnly)
    if src is None:raise ValueError("Cannot open input raster.")
    if not src.GetProjection():
        src=None
        raise ValueError("Raster To Polyline requires a raster with a defined coordinate reference system.")
    memory=ogr.GetDriverByName("Memory").CreateDataSource("contours")
    srs=osr.SpatialReference();srs.ImportFromWkt(src.GetProjection())
    layer=memory.CreateLayer("contours",srs,ogr.wkbLineString)
    layer.CreateField(ogr.FieldDefn("elevation",ogr.OFTReal))
    if float(interval) <= 0:
        memory=None;src=None
        raise ValueError("Contour interval must be greater than zero.")
    gdal.ContourGenerate(src.GetRasterBand(1),float(interval),0,0,[],0,0,layer,-1,0)
    features=[]
    source_srs=osr.SpatialReference()
    source_srs.ImportFromWkt(src.GetProjection())
    target_srs=osr.SpatialReference()
    target_srs.ImportFromEPSG(4326)
    source_srs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    target_srs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    coordinate_transform=osr.CoordinateTransformation(source_srs,target_srs) if not source_srs.IsSame(target_srs) else None
    for i,f in enumerate(layer):
        g=f.GetGeometryRef()
        if g:
            g=g.Clone()
            if coordinate_transform is not None:g.Transform(coordinate_transform)
            features.append(_feature(json.loads(g.ExportToJson()),{"elevation":f.GetField("elevation")},i+1))
    memory=None;src=None
    return {"kind":"vector","geojson":_collection(features),"crs":"EPSG:4326","contours":len(features)}


def las_capabilities():
    from osgeo import gdal, ogr
    names=[]
    for i in range(gdal.GetDriverCount()):
        name=gdal.GetDriver(i).ShortName
        if name and any(token in name.upper() for token in ("LAS","LAZ","PDAL","DXF","XLSX")):names.append(name)
    for i in range(ogr.GetDriverCount()):
        name=ogr.GetDriver(i).GetName()
        if name and any(token in name.upper() for token in ("LAS","LAZ","PDAL","DXF","XLSX")) and name not in names:names.append(name)
    return {"kind":"table","title":"Installed point-cloud / CAD / spreadsheet drivers","rows":[{"driver":n} for n in names]}


def convert_dataset(input_path, output_path, driver_name, layer_name="aGIS_Output"):
    from osgeo import gdal, ogr
    source=gdal.OpenEx(input_path,gdal.OF_VECTOR|gdal.OF_READONLY)
    if source is None:source=gdal.OpenEx(input_path,gdal.OF_RASTER|gdal.OF_READONLY)
    if source is None:raise ValueError("GDAL/OGR cannot read the selected input dataset.")
    driver=ogr.GetDriverByName(driver_name) or gdal.GetDriverByName(driver_name)
    if driver is None:raise ValueError("Required GDAL/OGR driver is not installed: "+driver_name)
    result=gdal.VectorTranslate(output_path,source,format=driver_name)
    if result is None:raise RuntimeError("GDAL conversion failed for driver "+driver_name)
    result=None;source=None
    return {"kind":"file","path":output_path,"driver":driver_name}



def excel_conversion(input_file, output_path, sheet=0):
    import pandas as pd
    extension = os.path.splitext(input_file)[1].lower()
    if extension not in (".xlsx", ".xlsm"):
        raise ValueError("Excel To Table currently supports .xlsx and .xlsm workbooks. Convert legacy .xls files to .xlsx first.")
    frame = pd.read_excel(input_file, sheet_name=sheet, engine="openpyxl")
    frame.to_csv(output_path, index=False, encoding="utf-8-sig")
    return {"kind":"file","path":output_path,"rows":int(len(frame)),
            "columns":[str(column) for column in frame.columns],"format":"UTF-8 CSV"}


def cad_conversion(input_file, output_path):
    from osgeo import gdal
    source = gdal.OpenEx(input_file, gdal.OF_VECTOR | gdal.OF_READONLY)
    if source is None:
        raise ValueError("The selected CAD file is not readable by the installed OGR CAD driver.")
    if gdal.GetDriverByName("GPKG") is None:
        raise RuntimeError("GeoPackage output driver is unavailable.")
    result = gdal.VectorTranslate(output_path, source, format="GPKG")
    if result is None:
        raise RuntimeError("CAD to GeoPackage conversion failed.")
    layers = [result.GetLayerByIndex(i).GetName() for i in range(result.GetLayerCount())]
    result = None
    source = None
    return {"kind":"file","path":output_path,"layers":layers,"format":"GeoPackage"}


def las_processing(input_file, output_path="", operation="inspect"):
    from osgeo import gdal, ogr
    source = gdal.OpenEx(input_file, gdal.OF_VECTOR | gdal.OF_RASTER | gdal.OF_READONLY)
    if source is None:
        available = las_capabilities().get("rows", [])
        raise RuntimeError("The installed GDAL/OGR build cannot open this LAS/LAZ file. Detected point-cloud drivers: " +
                           (", ".join(x.get("driver","") for x in available) or "none"))
    info = {"kind":"table","title":"LAS/LAZ dataset information","rows":[]}
    if hasattr(source, "GetLayerCount") and source.GetLayerCount() > 0:
        for i in range(source.GetLayerCount()):
            layer = source.GetLayerByIndex(i)
            info["rows"].append({"layer":layer.GetName(),"features":layer.GetFeatureCount(),
                                 "geometry_type":ogr.GeometryTypeToName(layer.GetGeomType())})
        if output_path:
            target = gdal.VectorTranslate(output_path, source, format="GPKG")
            if target is None: raise RuntimeError("LAS/LAZ to GeoPackage conversion failed.")
            target = None
            return {"kind":"file","path":output_path,"format":"GeoPackage"}
    else:
        info["rows"].append({"width":source.RasterXSize,"height":source.RasterYSize,
                             "bands":source.RasterCount,"driver":source.GetDriver().ShortName})
    source = None
    return info


def vector_to_cad(input_geojson, output_path):
    from osgeo import gdal
    temporary = os.path.join(tempfile.gettempdir(), "agis_export_" + str(abs(hash(input_geojson))) + ".geojson")
    with open(temporary, "w", encoding="utf-8") as stream:
        stream.write(json.dumps(_fc(input_geojson)))
    source = gdal.OpenEx(temporary, gdal.OF_VECTOR | gdal.OF_READONLY)
    if source is None: raise ValueError("Could not stage vector input for CAD export.")
    driver = gdal.GetDriverByName("DXF")
    if driver is None: raise RuntimeError("The installed GDAL/OGR build has no DXF CAD export driver.")
    result = gdal.VectorTranslate(output_path, source, format="DXF")
    source = None
    if result is None: raise RuntimeError("Vector to DXF conversion failed.")
    result = None
    return {"kind":"file","path":output_path,"format":"DXF"}


def weighted_overlay(raster_paths, output_path, options=None):
    """ArcGIS-style weighted overlay over multiple ranked raster inputs."""
    import rasterio
    options = options or {}
    if isinstance(raster_paths, str):
        try: raster_paths = json.loads(raster_paths)
        except Exception: raster_paths = [raster_paths]
    raster_paths = [str(p) for p in raster_paths if str(p).strip()]
    if len(raster_paths) < 2: raise ValueError("Select at least two input rasters for Weighted Overlay.")
    weights = [float(x) for x in str(options.get("weights", "")).split(",") if x.strip()]
    if len(weights) != len(raster_paths): weights = [100.0 / len(raster_paths)] * len(raster_paths)
    if any(not np.isfinite(w) or w < 0 for w in weights) or sum(weights) <= 0:
        raise ValueError("Provide one non-negative weight per raster; total must be greater than zero.")
    weights = np.asarray(weights, dtype="float64"); weights /= weights.sum()
    class_from, class_to, class_by = float(options.get("from", 1)), float(options.get("to", 5)), float(options.get("by", 1))
    output_classes = int(options.get("output_classes", 5))
    if not np.isfinite(class_from + class_to + class_by) or class_by <= 0 or class_to < class_from:
        raise ValueError("Class range must satisfy From <= To and By > 0.")
    if output_classes < 2 or output_classes > 255: raise ValueError("Output classes must be between 2 and 255.")
    expected = np.arange(class_from, class_to + class_by * 0.5, class_by)
    if expected.size < 2 or expected.size > 255: raise ValueError("From/To/By must produce 2–255 input classes.")
    groups = str(options.get("ranks", "")).split("|")
    if len(groups) != len(raster_paths): groups = [""] * len(raster_paths)
    rank_tables = []
    for group in groups:
        vals = [float(x.strip()) for x in group.split(",") if x.strip()]
        if not vals: vals = list(range(1, len(expected) + 1))
        if len(vals) != len(expected) or any(not np.isfinite(v) for v in vals):
            raise ValueError("Enter one rank per input class for every raster, separated by | between rasters.")
        rank_tables.append(np.asarray(vals, dtype="float64"))
    arrays=[]; base_profile=None; base_grid=None
    for path in raster_paths:
        with rasterio.open(path) as src:
            grid=(src.crs,src.transform,src.width,src.height)
            if base_grid is None: base_grid,base_profile=grid,src.profile.copy()
            elif grid != base_grid: raise ValueError("All inputs must have identical CRS, extent, dimensions and cell alignment.")
            arr=src.read(1).astype("float64"); valid=np.isfinite(arr)
            if src.nodata is not None: valid &= arr != src.nodata
            arrays.append((arr,valid))
    common=np.logical_and.reduce([v for _,v in arrays])
    if not np.any(common): raise ValueError("Input rasters have no common valid cells.")
    score=np.zeros(common.shape,dtype="float64")
    for (arr,_),ranks,weight in zip(arrays,rank_tables,weights):
        idx=np.rint((arr-class_from)/class_by).astype("int64")
        in_range=(idx>=0)&(idx<len(ranks))&(np.abs(arr-(class_from+idx*class_by))<=abs(class_by)*1e-6)
        if np.any(common & ~in_range): raise ValueError("Raster values do not match From/To/By; reclassify inputs first.")
        score[common]+=ranks[idx[common]]*weight
    lo,hi=float(score[common].min()),float(score[common].max())
    result=np.full(common.shape,np.nan,dtype="float32")
    if hi<=lo: result[common]=1
    else: result[common]=(np.minimum(output_classes-1,np.floor((score[common]-lo)/(hi-lo)*output_classes))+1).astype("float32")
    base_profile.update(driver="GTiff",count=1,dtype="float32",nodata=np.nan,compress="deflate")
    with rasterio.open(output_path,"w",**base_profile) as dst: dst.write(result,1)
    return {"kind":"raster","path":output_path,"weights":weights.tolist(),"output_classes":output_classes,
            "message":"Multi-raster weighted ranking completed."}


def run_advanced_tool(tool, input_geojson="", second_geojson="", raster_path="",
                      second_raster_path="", options_json="{}", output_path=""):
    """One entry point used by Kotlin. Returns a JSON object string."""
    options = _loads(options_json)
    key = str(tool).strip().lower()
    raster_ops = {
        "fill", "fill sinks", "fill depressions", "flow direction", "flow direction d8",
        "d8", "flow accumulation", "watershed", "basin", "stream order", "strahler order"
    }
    interpolation_names = {
        "interpolation", "idw", "inverse distance weighted", "idw interpolation",
        "kriging", "ordinary kriging", "kriging interpolation", "nearest neighbor interpolation"
    }
    statistics_names = {
        "global moran's i", "global moran i", "getis-ord gi*", "getis ord gi*",
        "local moran's i", "local moran i", "ols", "gwr"
    }
    network_names = {
        "route", "shortest path", "closest facility", "service area",
        "od cost matrix", "location-allocation", "location allocation"
    }
    if key == "weighted overlay":
        result = weighted_overlay(raster_path, output_path, options)
    elif key in raster_ops:
        result = hydrology(raster_path, output_path, key, options)
    elif key in ("distance accumulation", "euclidean distance", "euclidean", "cost distance"):
        result = distance_analysis(raster_path, output_path, key, second_raster_path or None, options)
    elif key in interpolation_names:
        default_method = {
            "interpolation": "IDW", "idw": "IDW", "inverse distance weighted": "IDW",
            "idw interpolation": "IDW", "kriging": "kriging", "ordinary kriging": "kriging",
            "kriging interpolation": "kriging", "nearest neighbor interpolation": "nearest"
        }.get(key, "IDW")
        result = interpolation(input_geojson, output_path, options.get("method", default_method),
                               options.get("field", ""), options)
    elif key in ("focal statistics", "block statistics"):
        result = focal_block(raster_path, output_path, options.get("stat", "mean"),
                             int(options.get("window", 3)), key == "block statistics")
    elif key == "zonal statistics":
        result = zonal_statistics(raster_path, input_geojson, options.get("field", ""), options)
    elif key == "viewshed":
        result = viewshed(raster_path, output_path, options)
    elif key == "line of sight":
        result = line_of_sight(raster_path, options)
    elif key in statistics_names:
        result = spatial_statistics(input_geojson, tool, options.get("field", ""), options)
    elif key in ("forest-based ml", "forest based ml", "forest classification"):
        result = forest_feature_classification(input_geojson, options.get("target_field", ""),
                                               options.get("predictors", ""))
    elif key in network_names:
        result = network_analysis(input_geojson, second_geojson, tool, options)
    elif key in ("define projection", "repair geometry", "feature to point", "feature to polygon"):
        result = _vector_management(input_geojson, tool, options)
        if key == "define projection":
            result["crs"] = options.get("crs", "EPSG:4326")
    elif key == "create tin":
        result = _make_tin(input_geojson, options.get("field", ""))
    elif key == "raster to point":
        result = raster_to_point(raster_path, int(options.get("maximum", 100000)))
    elif key in ("raster to polyline", "contour to polyline"):
        result = raster_to_polyline(raster_path, output_path, float(options.get("interval", 10)))
    elif key == "driver capabilities":
        result = las_capabilities()
    elif key == "excel to table":
        result = excel_conversion(options.get("input_file", ""), output_path, int(options.get("sheet", 0)))
    elif key == "cad conversion":
        result = cad_conversion(options.get("input_file", ""), output_path)
    elif key == "las/laz processing":
        result = las_processing(options.get("input_file", ""), output_path, options.get("operation", "inspect"))
    elif key in ("export cad", "vector to cad", "vector to cad (dxf)"):
        result = vector_to_cad(input_geojson, output_path)
    else:
        raise ValueError("Tool is not implemented: " + str(tool))
    return json.dumps(result, allow_nan=False)
