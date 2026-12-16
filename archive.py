# SPDX-License-Identifier: MPL-2.0

import zipfile


def write_entry(archive, name, payload):
    """Store an entry with fixed permissions and timestamp."""
    entry = zipfile.ZipInfo(name)
    entry.create_system = 3
    entry.external_attr = 0o100644 << 16
    archive.writestr(entry, payload, compress_type=zipfile.ZIP_DEFLATED)
