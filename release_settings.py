# SPDX-License-Identifier: MPL-2.0

import os
from pathlib import Path

PROJECT = Path(__file__).resolve().parent
WORKSPACE = PROJECT.parents[1] if PROJECT.parent.name == "project" else PROJECT
VERSION = "1.0.0-beta"
PROTOCOL = 57
LICENSE = "MPL-2.0 AND LicenseRef-ARR-Assets"
BUILD = Path(os.environ.get("AEROSIM_BUILD_DIR", WORKSPACE / "build/aerodynamics-0600" / VERSION)).resolve()
OUTPUTS = Path(os.environ.get("AEROSIM_OUTPUTS", WORKSPACE / "outputs")).resolve()
COMPILE_LIBS = Path(os.environ.get("AEROSIM_COMPILE_LIBS",
    WORKSPACE / "build/handoff-original054/kit/compile-libs")).resolve()
STEM = f"create_aerosim-{VERSION}"
