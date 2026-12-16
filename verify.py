# SPDX-License-Identifier: MPL-2.0

import subprocess
import sys

from release_settings import BUILD as out, PROJECT as project, WORKSPACE as root
out.mkdir(parents=True,exist_ok=True)
with (out/'final-build.log').open('w',encoding='utf8') as log:
    subprocess.run([sys.executable,str(project/'build.py')],cwd=root,stdout=log,stderr=subprocess.STDOUT,check=True)
subprocess.run([sys.executable,str(project/'release.py')],cwd=root,check=True)

