# SPDX-License-Identifier: MPL-2.0

"""Author the two visor palettes and native 32 px inventory sprites from indexed pixel art."""
import argparse
import json
from pathlib import Path
import struct
import zlib


TEXTURES = Path(__file__).resolve().parents[1] / 'resources/assets/aerodynamics/textures'
FRAME = {
    '.': (0, 0, 0, 0), '#': (33, 25, 26, 255),
    'd': (55, 42, 42, 255), 's': (91, 65, 49, 255),
    'b': (144, 93, 53, 255), 'g': (192, 133, 68, 255),
    'h': (228, 170, 91, 255), 'r': (247, 202, 122, 255),
}
LENSES = {
    '': {
        'L': (197, 108, 44, 255), 'S': (114, 53, 31, 255),
        'H': (232, 151, 62, 255), 'R': (248, 187, 104, 255),
    },
    '_bound': {
        'L': (52, 129, 198, 255), 'S': (32, 64, 126, 255),
        'H': (74, 159, 216, 255), 'R': (128, 193, 231, 255),
    },
}

# One continuous lens with no center divider. Brass appears only at the two ends.
ICON_ROWS = (
    '.....SSSSSSHHHHSSSSSS.....',
    '...SHLLLLLLLLLLLLLLLLHS...',
    '..HLLLLLLLLLLLLLLLLLLLLH..',
    '.hHLLLLLLLLLLLLLLLLLLLLHh.',
    'grHLLLLLLLLLLLLLLLLLLLLHrg',
    'bsSLHHHLLLLLLLLLLHHHLLSSsb',
    '.bSLLLLLLLLLLLLLLLLLLLLSb.',
    '...SSLLLLLLLLLLLLLLLLSS...',
    '.....SSSSLLLLLLLLSSSS.....',
    '.........SSSSSSSS.........',
)
ORANGE_HOLO = {'S': (67, 31, 20, 165), 'L': (101, 56, 28, 199), 'H': (160, 89, 39, 228)}
BLUE_HOLO = {'S': (19, 48, 98, 166), 'L': (28, 85, 169, 202), 'H': (53, 140, 214, 231)}
BLUE_FLASH = (0, 9, 17, 4, 24, 10, 3, 0)
SCAN_ROWS = (0, 1, 2, 3, 4, 5, 6, 8)


def png(rows):
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))

    width = len(rows[0])
    scanlines = b''.join(b'\0' + bytes(channel for pixel in row for channel in pixel) for row in rows)
    header = struct.pack('>IIBBBBB', width, len(rows), 8, 6, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header) + chunk(b'IDAT', zlib.compress(scanlines, 9)) + chunk(b'IEND', b'')


def inventory(palette, frame=None):
    rows = [[palette['.']] * 32 for _ in range(32)]
    top = (32 - len(ICON_ROWS)) // 2
    for offset, line in enumerate(ICON_ROWS):
        left = (32 - len(line)) // 2
        for column, pixel in enumerate(line):
            red, green, blue, alpha = palette[pixel]
            if frame is not None and pixel in BLUE_HOLO:
                boost = BLUE_FLASH[frame]
                scan = offset == SCAN_ROWS[frame] and pixel != 'S'
                red = min(255, red + boost + (35 if scan else 0))
                green = min(255, green + boost * 2 + (43 if scan else 0))
                blue = min(255, blue + boost + (28 if scan else 0))
            rows[top + offset][left + column] = red, green, blue, alpha
    return rows


def visor_atlas(palette):
    # Material columns addressed by the existing mesh UVs. Legacy light-overlay slots are blank.
    row = [palette['.'], (*palette['L'][:3], 174), (*palette['H'][:3], 204), palette['s'],
           palette['g'], palette['g'], palette['.'], palette['.']] + [palette['d']] * 8
    return png([row] * 16)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--check', action='store_true')
    check = parser.parse_args().check
    frames = [row for frame in range(len(BLUE_FLASH)) for row in inventory(FRAME | BLUE_HOLO, frame)]
    animation = {'animation': {'width': 32, 'height': 32, 'frames': [
        {'index': index, 'time': duration}
        for index, duration in enumerate((5, 2, 2, 3, 2, 2, 3, 4))
    ]}}
    textures = {
        'item/aero_goggles.png': png(inventory(FRAME | ORANGE_HOLO)),
        'item/aero_goggles_bound.png': png(frames),
        'item/aero_goggles_bound.png.mcmeta': (json.dumps(animation, indent=2) + '\n').encode(),
    }
    for suffix, glass in LENSES.items():
        atlas = visor_atlas(FRAME | glass)
        textures[f'item/aero_goggles_model{suffix}.png'] = atlas
        textures[f'models/armor/aero_goggles{suffix}.png'] = atlas
    for name, content in textures.items():
        path = TEXTURES / name
        if check:
            if not path.is_file() or path.read_bytes() != content:
                raise SystemExit(f'Outdated visor texture: {path}')
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)


if __name__ == '__main__':
    main()
