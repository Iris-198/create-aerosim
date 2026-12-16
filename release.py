# SPDX-License-Identifier: MPL-2.0

"""Inspect the offline verification output and stage the release files."""

from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import tomllib
from zipfile import ZipFile

from archive import write_entry
from release_settings import BUILD, COMPILE_LIBS, LICENSE, OUTPUTS, PROJECT, PROTOCOL, STEM, VERSION


REQUIRED_PASSES = {
    'FireControlPolyhedronTest': 'document IDs, triangle topology and panel areas passed',
    'FlightCorrectionsTest': '22 passed',
    'RotorPhysicsTest': '21 passed',
    'HullDragAssistTest': '3 assist levels preserve square/streamlined separation',
    'ControllerModelSmokeTest': 'controller models and six pitch facings passed',
    'ControllerIntegrationTest': 'menu synchronization, grid, and native sail skin passed',
    'WingPlannerLayoutSmokeTest': 'visible labels, control rows and left-aligned body tabs passed',
    'RotorAudioSmokeTest': 'layered audio, blade-pass frequency, voice cap and fallback passed',
    'PitchRoutingSmokeTest': 'six-way fitted blades, shared pitch geometry, preview and signed loads passed',
    'RotorModesSmokeTest': 'depth-safe visibility, independent mode routing, reactions and audio packet passed',
    'RotorHotfixSmokeTest': 'held collective, manual handoff, binding and planner lock passed',
    'CompressibleFlightSmokeTest': 'atmosphere, sections, shocks, area rule and rotor loads passed',
    'ControlDerivativeSmokeTest': 'elevator, ailerons, rudder, flaps, collective and cached updates passed',
    'RegionalAerodynamicsSmokeTest': 'regional expansion, separation fallback and cached area-rule drag passed',
    'PhysicsLodSmokeTest': 'single 5 ms threshold, admission and HUD cooldown passed',
    'AeroShipStateSmokeTest': 'immutable samples, accepted loads and solve events passed',
    'GogglesAppearanceSmokeTest': 'holographic icons, blue animation, held palettes and glint passed',
    'SonicBoomSmokeTest': 'analytic distance, audible mix and near camera response passed',
    'ReleaseProtocolTest': 'required channels and beta negotiation passed',
    'ConfigMigrationSmokeTest': 'defaults, legacy migration and custom settings passed',
}
NOTICES = ('LICENSE', 'ASSETS-LICENSE', 'DEPENDENCIES.md', 'SOURCE-NOTICE.txt')
SOURCE_FILES = (*NOTICES, 'README.md', 'CHANGELOG.md', 'BASE-SOURCE-ORIGINS.json',
                'COMPILE-CLASSPATH.sha256', 'archive.py', 'build.py', 'verify.py', 'release.py',
                'release_settings.py', 'audio-source/build_release_audio.py')


def verify_performance(log):
    fixture = re.search(
        r'FlightBudgetBenchmark fixture: panels_per_ship=(\d+) rotors_per_ship=(\d+) blades_per_rotor=(\d+)', log)
    assert fixture and tuple(map(int, fixture.groups())) == (1000, 4, 8), 'Unexpected performance fixture'
    samples = re.findall(
        r'FlightBudgetBenchmark (SIMPLE|SIMULATION): ships=(\d+) ship_p95_ms=([\d.]+) '
        r'aggregate_p95_ms=([\d.]+) aggregate_max_ms=([\d.]+) fit_max_ms=([\d.]+) '
        r'ship_max_ms=([\d.]+) gc_ms=(\d+) over_5_ms=(\d+)', log)
    runs = [dict(mode=mode, ships=int(ships), ship_p95_ms=float(ship), aggregate_p95_ms=float(total),
                 aggregate_max_ms=float(max_step), warm_fit_max_ms=float(fit), ship_max_ms=float(ship_max),
                 gc_ms=int(gc), ship_steps_over_5_ms=int(over_five))
            for mode, ships, ship, total, max_step, fit, ship_max, gc, over_five in samples]
    assert len(runs) == 3
    assert {(run['mode'], run['ships']) for run in runs} == {('SIMPLE', 4), ('SIMULATION', 2), ('SIMULATION', 4)}
    cold = list(map(float, re.findall(r'FlightBudgetBenchmark cold_fit_ms=([\d.]+)', log)))
    startup = re.search(r'FlightBudgetBenchmark startup_preload_ms=([\d.]+) first_fit_after_preload_ms=([\d.]+)', log)
    assert len(cold) == 3 and startup, 'Missing cold or warmed fit measurements'
    first_warm = float(startup[2])
    warm_max = max(first_warm, *(run['warm_fit_max_ms'] for run in runs))
    simulation_p95 = max(run['ship_p95_ms'] for run in runs if run['mode'] == 'SIMULATION')
    assert max(cold) <= 80, f'Asynchronous cold-fit limit exceeded: {cold}'
    assert warm_max <= 20, f'Warm-fit limit exceeded: {warm_max} ms'
    assert simulation_p95 < 0.50, f'SIMULATION ship p95 reached {simulation_p95} ms'
    controls = {mode: float(elapsed) for mode, elapsed in re.findall(
        r'ControlDerivativeBenchmark (SIMPLE|SIMULATION): four_controls_p95_ms=([\d.]+)', log)}
    assert set(controls) == {'SIMPLE', 'SIMULATION'}
    return {
        'fixture': {'panels_per_ship': 1000, 'rotors_per_ship': 4, 'blades_per_rotor': 8},
        'async_cold_fit': {'category': '冷态豁免', 'limit_ms': 80, 'samples_ms': cold, 'max_ms': max(cold)},
        'warm_fit': {'limit_ms': 20, 'first_fit_ms': first_warm, 'max_ms': warm_max},
        'startup_preload_ms': float(startup[1]),
        'simulation_ship_p95': {'strict_limit_ms': 0.50, 'max_ms': simulation_p95},
        'runs': runs,
        'four_control_step_p95_ms': controls,
    }


def verify_jar(jar_path):
    source_root = PROJECT / 'src'
    resource_root = PROJECT / 'resources'
    sources = {p.relative_to(source_root).with_suffix('').as_posix() for p in source_root.rglob('*.java')}
    resources = {p.relative_to(resource_root).as_posix() for p in resource_root.rglob('*') if p.is_file()}
    with ZipFile(jar_path) as jar:
        names = set(jar.namelist())
        assert len(names) == len(jar.namelist()) and jar.testzip() is None
        assert not any(name.lower().endswith('.jar') for name in names), 'Bundled dependency JAR'
        classes = {name for name in names if name.endswith('.class')}
        assert all(name.startswith('aerocore/') for name in classes)
        assert {name.removesuffix('.class').split('$')[0] for name in classes} == sources
        assert names - classes == resources | set(NOTICES)
        for name in NOTICES:
            assert jar.read(name) == (PROJECT / name).read_bytes()

        metadata = tomllib.loads(jar.read('META-INF/neoforge.mods.toml').decode('utf-8'))
        assert metadata['license'] == LICENSE
        assert 'issueTrackerURL' not in metadata or metadata['issueTrackerURL'].strip(), 'Empty issue tracker URL'
        assert len(metadata['mods']) == 1
        mod = metadata['mods'][0]
        assert (mod['modId'], mod['version'], mod['displayName']) == ('aerodynamics', VERSION, 'create_aerosim')
        public_types = ('AerodynamicLoads', 'AeroShipState', 'AeroSolveEvent$Before', 'AeroSolveEvent$After')
        assert all(f'aerocore/api/{name}.class' in classes for name in public_types)
        config = jar.read('aerocore/mod/AeroConfig.class')
        assert all(key not in config for key in (b'physicsLog', b'compensationOnly'))

        mixins = json.loads(jar.read('aerodynamics.mixins.json'))
        prefix = mixins['package'].replace('.', '/')
        mixin_names = mixins['mixins'] + mixins['client'] + mixins.get('server', [])
        assert len(set(mixin_names)) == len(mixin_names)
        assert all(f'{prefix}/{name}.class' in classes for name in mixin_names)
        assert {'PitchBearingIdentityMixin', 'RotorSkinPitchMixin', 'WingPlannerRotorPitchMixin'} <= set(mixins['mixins'])
        retired = {'RotorBladeBatchMixin', 'RotorBladeRenderMixin', 'RotorFlywheelRenderMixin'}
        assert retired.isdisjoint(mixin_names)

        assets = 'assets/aerodynamics'
        language = {locale: json.loads(jar.read(f'{assets}/lang/{locale}.json')) for locale in ('en_us', 'zh_cn')}
        assert language['en_us'].keys() == language['zh_cn'].keys(), 'English and Chinese keys differ'
        audio = json.loads(jar.read(f'{assets}/sounds.json'))
        credits = json.loads(jar.read(f'{assets}/audio-credits.json'))
        assert credits['license'] == 'LicenseRef-ARR-Assets' and credits['recordings'] == []
        assert credits['generator'] in SOURCE_FILES
        samples = {f'{name}.ogg' for name in audio}
        assert samples == set(credits['generated'])
        assert {name for name in names if name.endswith('.ogg')} == {f'{assets}/sounds/{s}' for s in samples}
        digests = set()
        for event, definition in audio.items():
            assert all(definition['subtitle'] in locale for locale in language.values())
            assert [sound['name'] for sound in definition['sounds']] == [f'aerodynamics:{event}']
            sample = jar.read(f'{assets}/sounds/{event}.ogg')
            assert sample.startswith(b'OggS')
            digests.add(sha256(sample).digest())
        assert len(digests) == len(samples)
        return {
            'compiled_class_families': len(sources),
            'class_files': len(classes),
            'registered_mixins': len(mixin_names),
            'locale_keys': {locale: len(keys) for locale, keys in language.items()},
            'generated_audio_samples': len(samples),
            'embedded_dependency_jars': 0,
        }


def verify_compile_libraries():
    expected = {}
    for line in (PROJECT / 'COMPILE-CLASSPATH.sha256').read_text(encoding='utf-8').splitlines():
        digest, name = line.split('  ', 1)
        expected[name] = digest
    actual = {path.name: path for path in COMPILE_LIBS.glob('*.jar')}
    assert actual.keys() == expected.keys(), 'Release compile classpath file set differs from the pinned manifest'
    for name, path in actual.items():
        with path.open('rb') as stream:
            assert sha256sum(stream) == expected[name], f'Compile dependency differs from the pinned manifest: {name}'


def sha256sum(stream):
    digest = sha256()
    while chunk := stream.read(1024 * 1024):
        digest.update(chunk)
    return digest.hexdigest()


def archive_and_rebuild(archive_path, jar_path, stage):
    paths = [PROJECT / name for name in SOURCE_FILES]
    for directory in ('src', 'resources', 'test', 'test-resources', 'audit', 'model-source'):
        paths.extend(p for p in (PROJECT / directory).rglob('*') if p.is_file()
                     and '__pycache__' not in p.parts and p.suffix != '.pyc')
    assert not any(path.suffix in ('.class', '.jar') for path in paths)
    with ZipFile(archive_path, 'w') as source:
        for path in sorted(paths):
            write_entry(source, path.relative_to(PROJECT).as_posix(), path.read_bytes())
    extracted = stage / 'source'
    rebuild = stage / 'rebuild'
    with ZipFile(archive_path) as source:
        assert source.testzip() is None and len(source.namelist()) == len(set(source.namelist()))
        source.extractall(extracted)
    env = dict(os.environ, AEROSIM_COMPILE_LIBS=str(COMPILE_LIBS), AEROSIM_BUILD_DIR=str(rebuild))
    with (BUILD / 'source-rebuild.log').open('w', encoding='utf-8') as log:
        subprocess.run([sys.executable, str(extracted / 'build.py'), '--compile-only'],
                       cwd=extracted, env=env, stdout=log, stderr=subprocess.STDOUT, check=True)
    assert (rebuild / jar_path.name).read_bytes() == jar_path.read_bytes(), 'Source archive rebuild differs from the release JAR'


def main():
    jar_path = BUILD / f'{STEM}.jar'
    log = (BUILD / 'final-build.log').read_text(encoding='utf-8', errors='replace')
    for name, marker in REQUIRED_PASSES.items():
        assert f'{name}: {marker}' in log, f'{name} did not pass'
    assert 'linkage_missing=0' in log
    package = verify_jar(jar_path)
    performance = verify_performance(log)
    verify_compile_libraries()
    OUTPUTS.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUTPUTS) as directory:
        stage = Path(directory)
        source = stage / f'{STEM}-sources.zip'
        archive_and_rebuild(source, jar_path, stage)
        jar = stage / jar_path.name
        jar.write_bytes(jar_path.read_bytes())
        hashes = {file.name: sha256(file.read_bytes()).hexdigest() for file in (jar, source)}
        sums = stage / f'{STEM}-SHA256SUMS.txt'
        sums.write_text(''.join(f'{digest}  {file}\n' for file, digest in hashes.items()), encoding='utf-8', newline='\n')
        report = stage / f'{STEM}-verification.json'
        report.write_text(json.dumps({
            'version': VERSION, 'channel': 'beta', 'minecraft': '1.21.1', 'protocol': PROTOCOL,
            'license': LICENSE, 'artifacts_sha256': hashes, 'package': package,
            'source_archive_rebuild_byte_identical': True, 'linkage_missing': 0,
            'offline_tests': list(REQUIRED_PASSES),
            'performance': performance,
            'watchdog': {'single_step_strictly_above_ms': 5, 'fallback_ticks': 20,
                         'simulation_admission_budget_ms': 1.6, 'hud_warning': True},
            'prior_in_game_acceptance': {'confirmed_by_user': True, 'through_version': '0.6.4.2'},
            'beta_in_game_checked': False,
            'beta_in_game_checks': ['wing planner menu spacing and tab navigation at the configured GUI scale',
                                    'wing planner inventory and hand rendering, with bound emission in low light',
                                    'rotor assemble/disassemble and moving skins in both modes',
                                    'asymmetric diagonal blade rendering and collective pitch',
                                    'controller assets on game resource reload',
                                    'new synthesized audio in the game mixer', 'live client/server join on protocol 57'],
        }, ensure_ascii=False, indent=2) + '\n', encoding='utf-8', newline='\n')
        for file in (jar, source, sums, report):
            file.replace(OUTPUTS / file.name)
    (BUILD / 'release-verification.json').write_bytes((OUTPUTS / report.name).read_bytes())
    for file, digest in hashes.items():
        print(OUTPUTS / file, digest)


if __name__ == '__main__':
    main()
