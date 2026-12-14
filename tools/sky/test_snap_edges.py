"""The depth model's edge cuts through a near object: part of it stays far and leaves a ghost copy when the
camera drifts (SKY-76). layers.snap_edges gives the object's whole matte its depth and takes the depth's spill
past the matte back to what lies behind.

tools/sky/.venv/bin/python -m pytest tools/sky/test_snap_edges.py
"""

import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers


def test_the_whole_object_takes_its_depth_and_the_spill_falls_back():
    depth = np.full((100, 100), 30, np.uint8)
    sky = np.zeros((100, 100), np.uint8)
    matte = np.zeros((100, 100), np.float32)
    matte[30:70, 30:70] = 1
    # The depth's object sits 6 px to the right of the matte: its left rim is far, a band right of it is near.
    depth[30:70, 36:76] = 180
    sky[30:70, 30:34] = 255
    snapped, cleared = layers.snap_edges(depth, sky, matte)
    assert (snapped[30:70, 30:70] == 180).all()
    assert (snapped[30:70, 70:76] == 30).all()
    assert (cleared[30:70, 30:70] == 0).all()


def test_a_neighbour_at_another_depth_keeps_its_own():
    depth = np.full((100, 100), 30, np.uint8)
    matte = np.zeros((100, 100), np.float32)
    matte[30:70, 30:70] = 1
    depth[30:70, 30:70] = 180
    depth[30:70, 72:80] = 90
    snapped, _ = layers.snap_edges(depth, np.zeros_like(depth), matte)
    assert (snapped[30:70, 72:80] == 90).all()


def test_no_object_changes_nothing():
    depth = np.random.default_rng(1).integers(0, 255, (50, 50), dtype=np.uint8)
    sky = np.zeros_like(depth)
    snapped, cleared = layers.snap_edges(depth, sky, np.zeros((50, 50), np.float32))
    assert (snapped == depth).all() and (cleared == sky).all()


def test_the_inside_away_from_the_edge_keeps_its_depth():
    depth = np.full((120, 120), 30, np.uint8)
    matte = np.zeros((120, 120), np.float32)
    matte[10:110, 10:110] = 1
    # Several objects under one matte (a field of flags): a far one in the middle stays far.
    depth[10:110, 10:110] = 200
    depth[50:70, 50:70] = 60
    snapped, _ = layers.snap_edges(depth, np.zeros_like(depth), matte)
    assert (snapped[50:70, 50:70] == 60).all()
