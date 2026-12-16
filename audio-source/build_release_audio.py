# SPDX-License-Identifier: MPL-2.0

"""Generate the release sound bank from seeded synthesis, without sampled recordings."""
import argparse
from math import tau
import os
from pathlib import Path
import shutil
import subprocess

import numpy as np

RATE = 24000
PASS_BANDS = (4, 8, 16, 32, 64, 128, 256, 512)
PROJECT = Path(__file__).resolve().parents[1]
SOUNDS = PROJECT / "resources/assets/aerodynamics/sounds"


def times(seconds):
    return np.arange(round(RATE * seconds)) / RATE


def level(signal, rms, peak=.86):
    return signal * min(rms / np.sqrt(np.mean(signal**2)), peak / np.max(np.abs(signal)))


def band(time, seed, low, high):
    noise = np.random.default_rng(seed).standard_normal(len(time))
    frequencies = np.fft.rfftfreq(len(time), 1 / RATE)
    response = (1 - np.exp(-.5*(frequencies / low)**2)) * np.exp(-.5*(frequencies / high)**2)
    filtered = np.fft.irfft(np.fft.rfft(noise)*response, len(time))
    return filtered / np.std(filtered)


def rotor_bed(seed, bass, hiss, fundamental, tone, rms):
    time = times(6)
    # Periodic envelopes keep the joint seamless. The BPF layer handles RPM-dependent pulses.
    gust = 1 + .16*np.sin(tau*4/6*time) + .1*np.sin(tau*7/6*time)
    motor = np.sin(tau*fundamental*time + .55*np.sin(tau*2/6*time))
    motor += .28*np.sin(tau*fundamental*2*time+.5)
    signal = .65*band(time, seed, 31, bass) + .35*band(time, seed+15, 120, hiss)
    return level(gust*signal + tone*motor, rms)


def blade_pass(hz):
    time = times(2)
    result = np.zeros_like(time)
    for harmonic in range(1, 44):
        freq = hz * harmonic
        if freq > 2400:
            break
        weight = np.exp(-harmonic/9) / np.sqrt(harmonic)
        weight *= (1-np.exp(-.5*(freq/20)**2))*np.exp(-.5*(freq/420)**2)
        result += weight*np.cos(tau*freq*time)
    return level(result, .11)


def boom(distant):
    time = times(2.8)
    signal = np.zeros_like(time)
    # Two pressure fronts followed by a short low rumble and a longer diffuse tail.
    for i, onset in enumerate((.055, .22 if distant else .155)):
        age = np.maximum(0, time-onset)
        active = time>=onset
        scale = 1 if i==0 else .71
        front = (1-np.exp(-age/.002))*np.exp(-age/(.064 if distant else .045))
        rumble = np.sin(tau*(46*age+8*(1-np.exp(-age*3))))*np.exp(-age/.28)
        crack = band(time, 821+i, 54, 185 if distant else 1150)*front
        tail = band(time, 882+i, 24, 105 if distant else 210)*np.exp(-age/(.53 if distant else .33))
        signal += scale*active*(.9*crack + (1-np.exp(-age/.007))*(.38*rumble+.25*tail))
    signal *= np.clip((2.8-time)/.35,0,1)
    return level(signal, .104 if distant else .137, .89)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--ffmpeg", default=os.environ.get("FFMPEG") or shutil.which("ffmpeg") or "ffmpeg")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    sounds = {
        "boundary_airflow": rotor_bed(19, 275, 1800, 30, 0, .12),
        "propeller_recording": rotor_bed(34, 245, 1350, 63, .32, .15),
        "rotor_wash": rotor_bed(47, 320, 2300, 30, 0, .19),
        "rotor_idle": rotor_bed(51, 155, 780, 37, .15, .13),
        "rotor_cruise": rotor_bed(72, 235, 1260, 63, .27, .17),
        "rotor_takeoff": rotor_bed(93, 335, 1770, 94, .22, .22),
        "sonic_boom_close": boom(False),
        "sonic_boom_distant": boom(True),
        **{f"rotor_pass_{hz}": blade_pass(hz) for hz in PASS_BANDS},
    }
    for name, signal in sounds.items():
        encoded = subprocess.run(
            [args.ffmpeg, "-v", "error", "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "pipe:0",
             "-fflags", "+bitexact", "-flags:a", "+bitexact", "-map_metadata", "-1",
             "-c:a", "libvorbis", "-q:a", "6", "-f", "ogg", "pipe:1"],
            input=signal.astype("<f4").tobytes(), capture_output=True, check=True
        ).stdout
        path = SOUNDS / f"{name}.ogg"
        if args.check:
            if path.read_bytes()!=encoded:
                raise SystemExit(f"Audio asset differs from its generator: {name}")
        else:
            path.write_bytes(encoded)


if __name__ == "__main__":
    main()
