import math, wave, struct, random

SR = 44100
DUR = 3.6
N = int(SR * DUR)
mix = [0.0] * N
TWO_PI = 2 * math.pi
random.seed(7)


def brass(freq, start, dur, vol=0.30):
    """Brass section voice: additive saw-ish stack, quick attack, two
    slightly-detuned oscillators for a section feel."""
    s = int(SR * start); n = min(N - s, int(SR * dur))
    for i in range(n):
        tt = i / SR
        atk = min(1.0, tt / 0.045)
        rel = min(1.0, max(0.0, (dur - tt) / 0.35))
        env = atk * (0.75 + 0.25 * rel) * rel ** 0.4
        w = 0.0
        for det in (-0.0035, 0.0035):
            f = freq * (1 + det)
            for h in range(1, 7):
                w += (1.0 / h) * math.sin(TWO_PI * f * h * tt)
        mix[s + i] += vol * env * w * 0.28


def timpani(freq, start, vol=0.5):
    """Orchestral hit: pitch-falling sine + thump noise."""
    s = int(SR * start); n = min(N - s, int(SR * 0.9))
    for i in range(n):
        tt = i / SR
        env = math.exp(-tt * 7.0)
        f = freq * (1.0 - 0.18 * min(1.0, tt * 18))
        w = math.sin(TWO_PI * f * tt)
        w += 0.5 * math.sin(TWO_PI * f * 1.5 * tt)
        w += 0.6 * (random.random() * 2 - 1) * math.exp(-tt * 30.0)
        mix[s + i] += vol * env * w


def crash(start, vol=0.22):
    """Cymbal swell: decaying noise, brighter at attack."""
    s = int(SR * start); n = min(N - s, int(SR * 2.2))
    for i in range(n):
        tt = i / SR
        env = math.exp(-tt * 2.2)
        w = (random.random() * 2 - 1)
        mix[s + i] += vol * env * w * (0.4 + 0.6 * math.exp(-tt * 6))


def swell(freq, start, dur, vol=0.08):
    """String swell underlay: slow attack sustained chord tone."""
    s = int(SR * start); n = min(N - s, int(SR * dur))
    for i in range(n):
        tt = i / SR
        atk = min(1.0, tt / 0.55)
        rel = min(1.0, max(0.0, (dur - tt) / 0.9))
        w = (math.sin(TWO_PI * freq * tt)
             + 0.5 * math.sin(TWO_PI * freq * 1.004 * tt)
             + 0.25 * math.sin(TWO_PI * 2 * freq * tt))
        mix[s + i] += vol * min(atk, rel) * w


Bb2, F3, Bb3, D4 = 116.54, 174.61, 233.08, 293.66
F4, Bb4, D5, F5, A5, Bb5 = 349.23, 466.16, 587.33, 698.46, 880.00, 932.33

# Opening timpani + low chord swell (the curtain rising)
timpani(87, 0.00, 0.55)
timpani(87, 0.32, 0.35)
for f in (Bb2, F3, Bb3, D4):
    brass(f, 0.02, 1.15, 0.30)
for f in (Bb2, F3, D4):
    swell(f * 2, 0.0, 1.6, 0.07)

# Rising fanfare stabs — F4 Bb4 D5 F5
brass(F4, 0.55, 0.42, 0.34)
brass(Bb4, 0.85, 0.42, 0.36)
brass(D5, 1.15, 0.45, 0.38)
brass(F5, 1.45, 0.55, 0.38)

# Climax: heroic held line over a full chord + crash + timpani
brass(A5, 1.85, 0.42, 0.40)
brass(Bb5, 2.25, 1.30, 0.44)
for f in (Bb2, F3, Bb3, D4, F4, D5):
    brass(f, 2.25, 1.35, 0.30)
timpani(87, 2.25, 0.60)
crash(2.28, 0.20)
for f in (Bb3, D4, F4):
    swell(f, 1.9, 1.7, 0.08)

# feedback-delay reverb for hall space
d1 = int(SR * 0.23)
for i in range(d1, N):
    mix[i] += mix[i - d1] * 0.25
for i in range(2 * d1, N):
    mix[i] += mix[i - 2 * d1] * 0.10

# master fade in/out + normalize
fi = int(SR * 0.04); fo = int(SR * 0.9)
for i in range(fi): mix[i] *= i / fi
for i in range(fo): mix[N - 1 - i] *= i / fo
peak = max(abs(x) for x in mix) or 1.0
mix = [x / peak * 0.88 for x in mix]

w = wave.open("app/src/main/res/raw/splash_theme.wav", "wb")
w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
w.writeframes(struct.pack("<%dh" % N, *[int(max(-1, min(1, x)) * 32767) for x in mix]))
w.close()
print("splash_theme.wav written:", N / SR, "s")
