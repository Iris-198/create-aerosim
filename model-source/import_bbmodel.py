# SPDX-License-Identifier: MPL-2.0

"""Bake the supplied Blockbench cubes and idle animation for the controller renderer."""

import argparse
import base64
from hashlib import sha256
import json
from math import cos, radians, sin
from pathlib import Path
import struct
import zlib


SOURCE = Path(__file__).resolve().with_name("controller.bbmodel")
ASSETS = SOURCE.parents[1] / "resources/assets/aerodynamics"
ZERO = (0, 0, 0)
# Top-left, bottom-left, bottom-right, top-right corners as seen from outside each face.
FACES = {
    "east": ((1, 1, 1), (1, 0, 1), (1, 0, 0), (1, 1, 0)),
    "west": ((0, 1, 0), (0, 0, 0), (0, 0, 1), (0, 1, 1)),
    "up": ((0, 1, 0), (0, 1, 1), (1, 1, 1), (1, 1, 0)),
    "down": ((0, 0, 1), (0, 0, 0), (1, 0, 0), (1, 0, 1)),
    "south": ((0, 1, 1), (0, 0, 1), (1, 0, 1), (1, 1, 1)),
    "north": ((1, 1, 0), (1, 0, 0), (0, 0, 0), (0, 1, 0)),
}
NORMALS = {
    "east": (1, 0, 0), "west": (-1, 0, 0), "up": (0, 1, 0),
    "down": (0, -1, 0), "south": (0, 0, 1), "north": (0, 0, -1),
}


def glass_etching():
    """A low-opacity, pixel-aligned corner pattern shared by each side pane."""
    rows = []
    for y in range(64):
        row = bytearray([0])
        for x in range(64):
            u, v = min(x, 63 - x), min(y, 63 - y)
            alpha = 83 if (u == 4 and 4 <= v <= 15) or (v == 4 and 4 <= u <= 15) else 0
            if (u == 7 and 7 <= v <= 11) or (v == 7 and 7 <= u <= 11) or (u, v) == (10, 10):
                alpha = 45
            row += bytes((180, 222, 232, alpha))
        rows.append(row)

    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))

    header = struct.pack('>IIBBBBB', 64, 64, 8, 6, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header) + chunk(b'IDAT', zlib.compress(b''.join(rows))) + chunk(b'IEND', b'')


def rotation(angles):
    """Apply the Blockbench ZYX Euler convention, with X applied first."""
    x, y, z = map(radians, angles)
    cx, cy, cz, sx, sy, sz = cos(x), cos(y), cos(z), sin(x), sin(y), sin(z)
    return (
        (cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx),
        (sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx),
        (-sy, cy * sx, cy * cx),
    )


def transform(vector, chain, direction=False):
    for matrix, pivot in chain:
        origin = ZERO if direction else pivot
        relative = tuple(value - offset for value, offset in zip(vector, origin))
        vector = tuple(sum(a * b for a, b in zip(row, relative)) + offset for row, offset in zip(matrix, origin))
    return vector


def lower_edge(quads):
    """Keep only points that can support the model as it pitches around X."""
    points = sorted({(quad["p"][i + 2], quad["p"][i + 1]) for quad in quads for i in range(0, 12, 3)})
    edge = []
    for z, y in points:
        while len(edge) >= 2:
            az, ay = edge[-2]
            bz, by = edge[-1]
            if (bz - az) * (y - ay) - (by - ay) * (z - az) > 0:
                break
            edge.pop()
        edge.append((z, y))
    return [[y, z] for z, y in edge]


def bake(source):
    model = json.loads(source)
    groups = {group["uuid"]: group for group in model["groups"]}
    elements = {element["uuid"]: element for element in model["elements"]}
    idle = next(animation for animation in model["animations"] if animation["name"] == "速度0待机动画")
    plane_id, track = next((key, value) for key, value in idle["animators"].items() if value["keyframes"])
    texture, = model["textures"]
    texture_bytes = base64.b64decode(texture["source"].split(",", 1)[1], validate=True)
    width, height = texture["uv_width"], texture["uv_height"]
    shell, aircraft = [], []
    exported = set()
    base_group = next(node for node in model["outliner"] if groups[node["uuid"]]["name"] == "bone")
    base_id, = (node for node in base_group["children"] if isinstance(node, str))
    base_top = 3.25
    accents, glass, etching = [], [], []

    def quad(side, lower, upper, chain, uv):
        points = [transform(tuple((lower[axis], upper[axis])[bit] for axis, bit in enumerate(corner)), chain)
                  for corner in FACES[side]]
        return {
            "p": [round(coordinate / 16, 8) for point in points for coordinate in point],
            "uv": uv,
            "n": [round(coordinate, 8) for coordinate in transform(NORMALS[side], chain, direction=True)],
        }

    def visit(node, parents=(), animated=False):
        if isinstance(node, dict):
            group = groups[node["uuid"]]
            chain = ((rotation(group.get("rotation", ZERO)), group["origin"]), *parents)
            for child in node["children"]:
                visit(child, chain, animated or node["uuid"] == plane_id)
            return

        cube = elements[node]
        if cube["type"] != "cube" or cube["box_uv"] or cube.get("inflate", 0):
            raise ValueError(f"Unsupported cube properties: {cube['name']}")
        if node in exported:
            raise ValueError(f"Duplicate cube in outliner: {cube['name']}")
        exported.add(node)
        chain = ((rotation(cube.get("rotation", ZERO)), cube["origin"]), *parents)
        lower = cube["from"]
        # Blockbench displays zero-width planes with this small thickness.
        upper = [end + .001 if start == end else end for start, end in zip(lower, cube["to"])]
        is_glass = not animated and node != base_id and all(upper[i] - lower[i] > 10 for i in range(3))
        if node == base_id:
            upper[1] = 2.75
        elif is_glass:
            lower = [lower[0], base_top, lower[2]]
        for side, face in cube["faces"].items():
            if face["texture"] != 0 or face.get("rotation", 0):
                raise ValueError(f"Unsupported texture or UV rotation: {cube['name']} {side}")
            u1, v1, u2, v2 = face["uv"]
            uv = [u1 / width, v1 / height, u1 / width, v2 / height,
                  u2 / width, v2 / height, u2 / width, v1 / height]
            target = aircraft if animated else glass if is_glass else shell if node == base_id else accents
            target.append(quad(side, lower, upper, chain, uv))
            if node == base_id:
                shell.append(quad(side, (-7.5, 2.75, -7.5), (7.5, base_top, 7.5), chain, uv))
            if is_glass and side not in ('up', 'down'):
                # Offset the etching onto the outer surface to avoid depth fighting.
                axis = 0 if side in ('east', 'west') else 2
                lo, hi = list(lower), list(upper)
                offset = NORMALS[side][axis] * .018
                lo[axis] += offset
                hi[axis] += offset
                etching.append(quad(side, lo, hi, chain, [0, 0, 0, 1, 1, 1, 1, 0]))

    for node in model["outliner"]:
        visit(node)
    if exported != elements.keys():
        raise ValueError("The outliner did not cover every source element")

    def keys(channel, axis, scale=1):
        keyframes = [key for key in track["keyframes"] if key["channel"] == channel]
        return [[key["time"], float(key["data_points"][0][axis]) * scale, key.get("easing", "linear")]
                for key in sorted(keyframes, key=lambda key: key["time"])]

    if len(glass) != 6 or len(etching) != 4:
        raise ValueError("Expected one Blockbench glass enclosure")
    return {
        "source_sha256": sha256(source).hexdigest(),
        "texture_sha256": sha256(texture_bytes).hexdigest(),
        "source_cube_count": len(exported),
        "shell": shell,
        "accents": accents,
        "glass": glass,
        "etching": etching,
        "aircraft": aircraft,
        "support": lower_edge(aircraft),
        "base_top": base_top / 16,
        "pivot": [coordinate / 16 for coordinate in groups[plane_id]["origin"]],
        "idle": {"seconds": idle["length"], "pitch": keys("rotation", "x"), "lift": keys("position", "y", 1 / 16)},
    }, texture_bytes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify the baked resources match the original")
    check = parser.parse_args().check
    mesh, texture = bake(SOURCE.read_bytes())
    for path, payload in (
        (ASSETS / "renderer/aero_controller.json", (json.dumps(mesh, separators=(",", ":")) + "\n").encode()),
        (ASSETS / "textures/block/aero_controller_model.png", texture),
        (ASSETS / "textures/block/aero_controller_glass_etching.png", glass_etching()),
    ):
        if check:
            if not path.is_file() or path.read_bytes() != payload:
                raise SystemExit(f"Stale Blockbench export: {path}. Run {Path(__file__).name} to regenerate it.")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(payload)
    print(f"Blockbench import: {mesh['source_cube_count']} cubes, {mesh['idle']['seconds']} s idle loop")


if __name__ == "__main__":
    main()
