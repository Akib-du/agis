import math
import os
import sys
import unittest
from unittest.mock import patch

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "python"))
import agis_advanced as advanced


class FakePoint:
    def __init__(self, x, y):
        self.x, self.y = x, y

    def GetX(self):
        return self.x

    def GetY(self):
        return self.y


class FakeGeometry:
    def __init__(self, feature_id, x, y):
        self.feature_id, self.x, self.y = feature_id, x, y

    def Centroid(self):
        return FakePoint(self.x, self.y)

    def Intersects(self, other):
        return abs(self.feature_id - other.feature_id) == 1


def feature(fid, x, y, properties):
    return {
        "type": "Feature",
        "id": str(fid),
        "geometry": {"type": "Point", "coordinates": [x, y]},
        "properties": properties,
    }


class HydrologyTests(unittest.TestCase):
    def test_flow_accumulation_counts_upstream_cells(self):
        downstream = np.array([[-1, 0, 1]], dtype=np.int64)
        result = advanced._flow_accumulation(downstream, [2, 1, 0])
        np.testing.assert_array_equal(result, np.array([[2.0, 1.0, 0.0]]))

    def test_priority_flood_fills_pit_and_returns_adjacent_parent(self):
        dem = np.array([
            [9, 9, 9, 9, 9],
            [9, 8, 8, 8, 9],
            [9, 8, 0, 8, 9],
            [9, 8, 8, 8, 9],
            [9, 9, 9, 9, 9],
        ], dtype=np.float64)
        valid = np.ones(dem.shape, dtype=bool)
        filled, parent = advanced._priority_fill(dem, valid, return_parent=True)
        self.assertEqual(filled[2, 2], 9.0)
        parent_index = int(parent[2 * dem.shape[1] + 2])
        self.assertGreaterEqual(parent_index, 0)
        pr, pc = divmod(parent_index, dem.shape[1])
        self.assertLessEqual(abs(pr - 2), 1)
        self.assertLessEqual(abs(pc - 2), 1)
        self.assertNotEqual((pr, pc), (2, 2))

    def test_d8_graph_is_acyclic_on_flat_filled_dem(self):
        dem = np.full((5, 5), 9.0, dtype=np.float64)
        valid = np.ones(dem.shape, dtype=bool)
        filled, parent = advanced._priority_fill(dem, valid, return_parent=True)
        direction, downstream, order = advanced._flow_graph(
            filled, valid, 1.0, 1.0, parent
        )
        self.assertEqual(len(order), dem.size)
        self.assertEqual(len(set(order)), dem.size)
        self.assertTrue(np.all(direction[1:4, 1:4] != 0))
        accumulation = advanced._flow_accumulation(downstream, order)
        self.assertEqual(accumulation.shape, dem.shape)
        self.assertGreater(float(accumulation.max()), 0.0)


class StatisticalTests(unittest.TestCase):
    def setUp(self):
        self.features = [
            feature(i, float(i), 0.0, {"value": float(i * i), "x": float(i),
                                       "class": "high" if i >= 4 else "low"})
            for i in range(1, 9)
        ]
        self.collection = {"type": "FeatureCollection", "aGIS_crs": "EPSG:32646",
                           "features": self.features}

    def _install_geometry_adapter(self):
        def make_geometry(geometry):
            x, y = geometry["coordinates"][:2]
            index = int(round(x))
            return FakeGeometry(index, float(x), float(y))
        return patch.object(advanced, "_ogr_geometry", side_effect=make_geometry), patch.object(
            advanced, "_is_geographic_crs", return_value=False
        )

    def test_global_moran_and_gi_star_return_rows(self):
        geo_patch, crs_patch = self._install_geometry_adapter()
        with geo_patch, crs_patch:
            moran = advanced.spatial_statistics(
                self.collection, "Global Moran's I", "value", {"weights": "queen"}
            )
            gi = advanced.spatial_statistics(
                self.collection, "Getis-Ord Gi*", "value", {"weights": "queen"}
            )
        self.assertEqual(moran["kind"], "table")
        self.assertTrue(math.isfinite(moran["rows"][0]["value"]))
        self.assertEqual(len(gi["rows"]), 8)
        self.assertIn("Gi_star_z", gi["rows"][0])
        self.assertIn("cluster_95", gi["rows"][0])

    def test_ols_and_gwr_return_coefficients(self):
        values = [feature(i, float(i), 0.0,
                          {"value": 2.0 * i + 1.0, "x": float(i)})
                  for i in range(1, 9)]
        collection = {"type": "FeatureCollection", "aGIS_crs": "EPSG:32646",
                      "features": values}
        geo_patch, crs_patch = self._install_geometry_adapter()
        with geo_patch, crs_patch:
            ols = advanced.spatial_statistics(collection, "OLS", "value",
                                               {"predictors": "x"})
            gwr = advanced.spatial_statistics(collection, "GWR", "value",
                                               {"predictors": "x", "bandwidth": 5})
        self.assertAlmostEqual(ols["rows"][0]["coefficients"]["x"], 2.0, places=6)
        self.assertAlmostEqual(ols["rows"][0]["coefficients"]["Intercept"], 1.0, places=6)
        self.assertEqual(len(gwr["rows"]), 8)

    def test_random_forest_returns_classified_features(self):
        result = advanced.forest_feature_classification(
            self.collection, "class", "x"
        )
        self.assertEqual(result["kind"], "vector")
        self.assertEqual(len(result["geojson"]["features"]), 8)
        self.assertIn("RF_PRED", result["geojson"]["features"][0]["properties"])


class NetworkTests(unittest.TestCase):
    def test_route_works_with_projected_network_coordinates(self):
        network = {
            "type": "FeatureCollection",
            "aGIS_crs": "EPSG:32646",
            "features": [{
                "type": "Feature", "properties": {},
                "geometry": {"type": "LineString",
                             "coordinates": [[500000, 2700000],
                                             [500100, 2700000],
                                             [500200, 2700000]]},
            }],
        }
        with patch.object(advanced, "_is_geographic_crs", return_value=False), patch.object(
            advanced, "_transform_xy", side_effect=lambda x, y, source, target: (float(x), float(y))
        ):
            result = advanced.network_analysis(
                network, tool="Route",
                options={"network_crs": "EPSG:32646",
                         "start_x": 500000, "start_y": 2700000,
                         "end_x": 500200, "end_y": 2700000},
            )
        self.assertEqual(result["kind"], "vector")
        coords = result["geojson"]["features"][0]["geometry"]["coordinates"]
        self.assertEqual(coords[0], [500000, 2700000])
        self.assertEqual(coords[-1], [500200, 2700000])


if __name__ == "__main__":
    unittest.main()
