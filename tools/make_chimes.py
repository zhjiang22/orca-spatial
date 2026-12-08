"""Synthesizes the three attention chimes (mono 16-bit 44.1 kHz WAV) used by Agent Orbit.

Original sounds generated from sine partials with a bell envelope; no third-party audio.
Usage: python3 -I tools/make_chimes.py app/src/main/assets/audio
"""
import math
import struct
import sys
import wave
from pathlib import Path

RATE = 44100


def bell(freq: float, start: float, dur: float, gain: float, t: float) -> float:
    if t < start or t > start + dur:
        return 0.0
    local = t - start
    attack = min(1.0, local / 0.006)
    decay = math.exp(-local * 6.5)
    # Slightly inharmonic upper partials give a soft glass/bell colour.
    partials = (1.0, 0.42 * math.sin(2 * math.pi * freq * 2.0 * local),
                0.18 * math.sin(2 * math.pi * freq * 3.01 * local))
    tone = math.sin(2 * math.pi * freq * local) * partials[0] + partials[1] + partials[2]
    return gain * attack * decay * tone


def render(notes, length: float) -> bytes:
    frames = []
    peak = 1e-9
    samples = []
    for i in range(int(RATE * length)):
        t = i / RATE
        v = sum(bell(f, s, d, g, t) for (f, s, d, g) in notes)
        samples.append(v)
        peak = max(peak, abs(v))
    scale = 0.5 / peak  # -6 dBFS peak
    fade = int(RATE * 0.02)
    for i, v in enumerate(samples):
        tail = min(1.0, (len(samples) - i) / fade)
        frames.append(struct.pack('<h', int(max(-1.0, min(1.0, v * scale * tail)) * 32767)))
    return b''.join(frames)


CHIMES = {
    # Rising fourth: "someone needs you".
    'chime_needs_you.wav': ([(659.25, 0.0, 0.45, 1.0), (880.0, 0.11, 0.5, 0.9)], 0.65),
    # Bright major third together: "finished".
    'chime_finished.wav': ([(1046.5, 0.0, 0.55, 0.8), (1318.5, 0.0, 0.55, 0.6)], 0.6),
    # Falling fifth, lower register: "failed".
    'chime_failed.wav': ([(440.0, 0.0, 0.4, 1.0), (293.66, 0.13, 0.5, 1.0)], 0.65),
}


def main(out_dir: str) -> None:
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    for name, (notes, length) in CHIMES.items():
        with wave.open(str(out / name), 'wb') as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(render(notes, length))
        print('wrote', out / name)


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'app/src/main/assets/audio')
