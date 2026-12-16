# SPDX-License-Identifier: MPL-2.0

"""Build the pitch controller's frame, flywheel, and inventory assembly."""

import argparse
import json
from pathlib import Path


MODELS = Path(__file__).resolve().parents[1] / 'resources/assets/aerodynamics/models'
BRASS = 'create:block/brass_casing'
SMALL = 'create:block/cogwheel_shaftless'
LARGE = 'create:block/large_cogwheel_shaftless'
FLYWHEEL = 'aerodynamics:block/pitch_controller_flywheel'
RODS = 'aerodynamics:block/pitch_controller_rods'
DIRECTIONS = ('north', 'south', 'east', 'west', 'up', 'down')


def box(lower, upper, material, *, rotation=0, uv=None):
    faces = {side: {'texture': '#' + material} for side in DIRECTIONS}
    if uv:
        for face in faces.values():
            face['uv'] = uv
    element = {'from': lower, 'to': upper, 'faces': faces}
    if rotation:
        element['rotation'] = {'axis': 'y', 'origin': [8, 8, 8], 'angle': rotation}
    return element


def casing():
    elements = [box([1, 13.65, 1], [15, 15, 15], 'brass')]
    # Four strips around the open center of the Create brass encased-shaft face.
    for x, z, X, Z in [(1, 1, 15, 6.25), (1, 9.75, 15, 15), (1, 6.25, 6.25, 9.75), (9.75, 6.25, 15, 9.75)]:
        part = box([x, .5, z], [X, 2.35, Z], 'brass')
        part['faces']['down'] = {'texture': '#opening', 'uv': [x, 16 - Z, X, 16 - z]}
        elements.append(part)
    for bottom, top in ((2.35, 2.95), (13.05, 13.65)):
        for edge in (1, 13.8):
            elements.append(box([2.6, bottom, edge], [13.4, top, edge + 1.2], 'brass', uv=[1, 2, 15, 4]))
            elements.append(box([edge, bottom, 2.6], [edge + 1.2, top, 13.4], 'brass', uv=[1, 2, 15, 4]))
    for x in (1.15, 13.4):
        for z in (1.15, 13.4):
            elements.append(box([x, 2.35, z], [x + 1.45, 13.65, z + 1.45], 'brass'))
            for bottom, top in ((2.35, 3.1), (12.9, 13.65)):
                elements.append(box([x - .24, bottom, z - .24], [x + 1.69, top, z + 1.69], 'brass', uv=[0, 0, 4, 4]))
    return {'parent': 'minecraft:block/block', 'textures': {'particle': BRASS, 'brass': BRASS,
            'opening': 'create:block/brass_gearbox'}, 'elements': elements}


def rods():
    elements = []
    for x in (4.4, 11.6):
        for z in (4.4, 11.6):
            elements.append(box([x - .26, 2.35, z - .26], [x + .26, 13.65, z + .26], 'brass'))
            for bottom, top in ((2.35, 2.85), (13.15, 13.65)):
                elements.append(box([x - .53, bottom, z - .53], [x + .53, top, z + .53], 'seat'))
    return {'parent': 'minecraft:block/block', 'textures': {'particle': BRASS, 'brass': 'create:block/brass_block',
            'seat': 'create:block/industrial_iron_block'}, 'elements': elements}


def shaft():
    elements = [box([7.22, .6, 7.22], [8.78, 13.5, 8.78], 'brass'),
                box([7.45, .59, 7.45], [8.55, 13.49, 8.55], 'brass', rotation=45),
                box([7.08, .5, 7.08], [8.92, 1.15, 8.92], 'drive')]
    return {'parent': 'minecraft:block/block', 'textures': {'particle': BRASS, 'brass': 'create:block/brass_block',
            'drive': 'create:block/industrial_iron_block'}, 'elements': elements}


def flywheel():
    elements = []
    # Four tangent segments repeated at 45 degrees make the open, octagonal rim.
    for angle in (0, 45):
        for bottom, top, outer, inner, material in ((7.3, 8.7, 13.32, 12.32, 'rim'),
                                                    (6.9, 7.3, 13.5, 12.15, 'brass'),
                                                    (8.7, 9.1, 13.5, 12.15, 'brass')):
            half = round((outer - 8) * .41421356, 4)
            # Separate the overlapped joins by a sub-pixel step so adjacent rim segments do not flicker.
            if angle:
                bottom -= .0125
                top += .0125
            for low, high in ((inner, outer), (16 - outer, 16 - inner)):
                elements.append(box([8 - half, bottom, low], [8 + half, top, high], material, rotation=angle))
                elements.append(box([low, bottom, 8 - half], [high, top, 8 + half], material, rotation=angle))
        elements.append(box([7.6, 7.64, 3.2], [8.4, 8.36, 12.8], 'brass', rotation=angle))
        elements.append(box([3.2, 7.64, 7.6], [12.8, 8.36, 8.4], 'brass', rotation=angle))
    elements.append(box([6.65, 6.7, 6.65], [9.35, 9.3, 9.35], 'rim'))
    elements.append(box([7, 6.4, 7], [9, 9.6, 9], 'brass'))
    return {'parent': 'minecraft:block/block', 'textures': {'particle': BRASS, 'brass': 'create:block/brass_block',
            'rim': 'create:block/industrial_iron_block'}, 'elements': elements}


def item():
    parts = {
        'case': {'parent': 'aerodynamics:block/pitch_controller'},
        'shaft': {'parent': 'aerodynamics:block/pitch_controller_shaft'},
        'rods': {'parent': RODS},
    }
    layout = [
        ('flywheel', FLYWHEEL, 0, 0, 0, .81, 0),
        ('upper_small', SMALL, 0, .278, 0, .22, 0),
        ('upper_large', LARGE, 0, .16875, 0, .29, 0),
        ('lower_large', LARGE, 0, -.16875, 0, .29, 0),
        ('lower_small', SMALL, 0, -.278, 0, .22, 0),
    ]
    for tier, y in (('upper', .16875), ('lower', -.16875)):
        for key, x, z in (('nw', -.225, -.225), ('ne', .225, -.225), ('sw', -.225, .225), ('se', .225, .225)):
            layout.append((tier + '_' + key, SMALL, x, y, z, .155, 22.5))
    for name, model, x, y, z, scale, angle in layout:
        parts[name] = {'parent': model, 'transform': {'origin': 'center', 'translation': [x, y, z],
                       'scale': [scale] * 3, 'rotation': {'y': angle}}}
    return {'parent': 'minecraft:block/block', 'loader': 'neoforge:composite',
            'display': {'gui': {'rotation': [30, 225, 0], 'scale': [.625] * 3}},
            'textures': {'particle': BRASS}, 'children': parts}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    check = parser.parse_args().check
    for name, model in (('block/pitch_controller', casing()), ('block/pitch_controller_flywheel', flywheel()),
                        ('block/pitch_controller_rods', rods()),
                        ('block/pitch_controller_shaft', shaft()),
                        ('item/pitch_controller', item())):
        path = MODELS / (name + '.json')
        content = (json.dumps(model, indent=2) + '\n').encode()
        if check:
            if not path.is_file() or path.read_bytes() != content:
                raise SystemExit(f'Stale pitch controller model: {path}. Run {Path(__file__).name} to regenerate it.')
        else:
            path.write_bytes(content)


if __name__ == '__main__':
    main()
