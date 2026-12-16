# SPDX-License-Identifier: MPL-2.0

"""Build the wing planner's beveled set square and hand-authored brass atlas."""

import argparse
import json
from math import exp, hypot, sqrt
from pathlib import Path

from build_goggles import png


ASSETS = Path(__file__).resolve().parents[1] / "resources/assets/aerodynamics"
SIZE = 96
ATLAS_WIDTH, ATLAS_HEIGHT = 256, 128
FACE_MARGIN = 4
ROOT = "wing_planner"
HEEL_MARK = ((8, 79, 3, 10), (8, 89, 12, 3))


def graduation_marks():
    for index in range(10):
        length = 8 if index % 2 == 0 else 4
        position = 21 + index * 6
        yield (5, position, length, 2)
        yield (position, 92 - length, 2, length)


def model_point(x, y, z):
    return 0.06 + x*.88/SIZE, .94 - y*.88/SIZE, z


def outer_triangle(inset):
    tip = inset * (1 + sqrt(2))
    return ((inset, tip), (inset, SIZE - inset), (SIZE - tip, SIZE - inset))


def opening(bevel):
    leg = 19 - bevel
    diagonal = (14.5 - bevel) * sqrt(2)
    return ((leg, leg + diagonal), (leg, SIZE - leg), (SIZE - leg - diagonal, SIZE - leg))


def square_mesh():
    outer, inner = outer_triangle(0), opening(0)
    rim, lip = outer_triangle(1.65), opening(1.4)
    faces = []

    def strip(first, z1, second, z2, reverse=False, edge_band=None):
        for i, (x, y) in enumerate(first):
            j = (i + 1) % 3
            points = ((first[i], z1), (first[j], z1), (second[j], z2), (second[i], z2))
            vertices = [model_point(x, y, z) for ((x, y), z) in points]
            if edge_band is None:
                back_offset = ATLAS_WIDTH // 2 if reverse else 0
                uv = [(x + FACE_MARGIN + back_offset, y + FACE_MARGIN) for ((x, y), _) in points]
            else:
                width = hypot(first[j][0]-x, first[j][1]-y)
                end = min(118, 6 + width * .82)
                uv = [(6, edge_band), (end, edge_band), (end, edge_band+6), (6, edge_band+6)]
            face = list(zip(vertices, uv))
            faces.append(face[::-1] if reverse else face)

    front, back = .553, .447
    outer_top, outer_bottom = .531, .469
    strip(rim, front, lip, front)
    strip(outer, outer_top, rim, front)
    strip(lip, front, inner, outer_top)
    strip(outer, outer_bottom, outer, outer_top, edge_band=105)
    strip(inner, outer_top, inner, outer_bottom, edge_band=119)
    strip(rim, back, lip, back, reverse=True)
    strip(outer, outer_bottom, rim, back, reverse=True)
    strip(lip, back, inner, outer_bottom, reverse=True)
    return faces, front


def inlay_face(rectangle, z):
    x, y, width, height = rectangle
    points = ((x, y), (x, y+height), (x+width, y+height), (x+width, y))
    return [(model_point(px, py, z), (px+FACE_MARGIN, py+FACE_MARGIN)) for px, py in points]


def model_obj():
    faces, front = square_mesh()
    groups = (
        ("face", faces),
        ("graduation", [inlay_face(rect, front + .001) for rect in graduation_marks()]),
        ("heel", [inlay_face(rect, front + .001) for rect in HEEL_MARK]),
    )
    lines = ["# Brass set square", f"mtllib {ROOT}.mtl", "o set_square"]
    start = 1
    for material, group in groups:
        lines.append(f"usemtl {material}")
        for face in group:
            for (x, y, z), (u, v) in face:
                lines.append(f"v {x:.8f} {y:.8f} {z:.8f}")
                lines.append(f"vt {u / ATLAS_WIDTH:.8f} {v / ATLAS_HEIGHT:.8f}")
            lines.append("f " + " ".join(f"{j}/{j}" for j in range(start, start+4)))
            start += 4
    return ("\n".join(lines) + "\n").encode()


def metal_color(x, y):
    def band(distance, width):
        return exp(-.5 * (distance / width)**2)

    def mix(base, reflected, amount):
        return tuple(old + (new-old)*amount for old, new in zip(base, reflected))

    if y >= 105:
        edge_height = y - (119 if y >= 119 else 105)
        edge_flash = .78*band(edge_height - 1.3, 1.6) + .16*band(x - 58, 16)
        return mix((115, 75, 22), (245, 205, 104), edge_flash)

    back = x >= ATLAS_WIDTH // 2
    u, v = x % (ATLAS_WIDTH // 2) - FACE_MARGIN, y - FACE_MARGIN
    diagonal = u + .60*v - 78
    # A large, soft reflection gives the plate its base sheen; a tighter reflected strip sells the polish.
    shade = .48 + .31*band(diagonal, 32) - .16*band(diagonal + 25, 11)
    base = mix((142, 99, 22) if back else (150, 104, 23), (226, 179, 69), shade)
    reflection = .45*band(diagonal, 10) + .24*band(diagonal + 2, 3.3)
    reflection += .23*band(v - .30*u - 38, 7.6)
    color = mix(base, (255, 247, 187), min(.9, reflection))
    outer_edge = min(u, SIZE-v, (v-u)/sqrt(2))
    inner_edge = max(19-u, v-(SIZE-19), 14.5-(v-u)/sqrt(2))
    bevel_flash = max(.64*band(outer_edge - 1.05, .88), .38*band(inner_edge + .35, 1.25))
    return mix(color, (255, 242, 174), bevel_flash)


def brass_rows(bound):
    rows = [[tuple(map(round, metal_color(x + .5, y + .5))) + (255,)
             for x in range(ATLAS_WIDTH)] for y in range(ATLAS_HEIGHT)]

    def pixel(x, y, color):
        rows[y + FACE_MARGIN][x + FACE_MARGIN] = (*color, 255)

    def stroke(x, y, dx, dy, length, color):
        for step in range(length):
            pixel(x + step*dx, y + step*dy, color)

    def fill(rectangle, color):
        x, y, width, height = rectangle
        for dy in range(height):
            stroke(x, y+dy, 1, 0, width, color)

    # Aligned engraved scales with alternating tick lengths on both square legs.
    stroke(15, 23, 0, 1, 54, (155, 111, 40))
    stroke(19, 82, 1, 0, 61, (155, 111, 40))
    tick_color = (136, 228, 191) if bound else (111, 76, 27)
    for rect in graduation_marks():
        fill(rect, tick_color)

    stroke(17, 27, 1, 1, 57, (172, 128, 51))
    # A pale core inside the wider enamel angle stays distinct from the graduated marks.
    enamel = (70, 222, 174) if bound else (156, 104, 49)
    core = (218, 255, 237) if bound else (231, 177, 89)
    for rect in HEEL_MARK:
        fill(rect, enamel)
    stroke(9, 79, 0, 1, 12, core)
    stroke(9, 90, 1, 0, 11, core)
    return rows


def item_model(name):
    model = {
        "loader": "neoforge:obj",
        "model": "aerodynamics:models/item/wing_planner.obj",
        "automatic_culling": False,
        "emissive_ambient": name != ROOT,
        "gui_light": "front",
        "textures": {key: f"aerodynamics:item/{name}" for key in ("particle", "brass")},
        "display": {
            "gui": {"rotation": [0, 0, 0], "scale": [.96]*3},
            "fixed": {"scale": [.90]*3},
            "ground": {"translation": [0, 2, 0], "scale": [.51]*3},
            "firstperson_righthand": {"rotation": [17, -25, 12], "translation": [1, 1, 0], "scale": [.79]*3},
            "firstperson_lefthand": {"rotation": [17, 25, -12], "translation": [1, 1, 0], "scale": [.79]*3},
            "thirdperson_righthand": {"rotation": [6, -24, -19], "scale": [.58]*3},
            "thirdperson_lefthand": {"rotation": [6, 24, 19], "scale": [.58]*3},
        },
    }
    if name == ROOT:
        model["overrides"] = [{"predicate": {"aerodynamics:bound": 1}, "model": "aerodynamics:item/wing_planner_bound"}]
    return (json.dumps(model, indent=2) + "\n").encode()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    payloads = {
        f"models/item/{ROOT}.obj": model_obj(),
        f"models/item/{ROOT}.mtl": "\n".join(
            f"newmtl {name}\nKa {light} {light} {light}\nKd 1 1 1\nmap_Kd #brass\n"
            for name, light in (("face", 0), ("graduation", .6), ("heel", 1))
        ).encode(),
    }
    for suffix in ("", "_bound"):
        name = ROOT + suffix
        payloads[f"models/item/{name}.json"] = item_model(name)
        payloads[f"textures/item/{name}.png"] = png(brass_rows(bool(suffix)))
    for name, content in payloads.items():
        path = ASSETS / name
        if args.check:
            if not path.is_file() or path.read_bytes() != content:
                raise SystemExit(f"Outdated wing planner asset: {path}")
        else:
            path.write_bytes(content)


if __name__ == "__main__":
    main()
