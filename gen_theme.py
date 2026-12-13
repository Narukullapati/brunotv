import math, wave, struct, array

SR = 44100
DUR = 3.6
N = int(SR * DUR)
mix = [0.0] * N
TWO_PI = 2 * math.pi

def note(freq, start, dur, vol=0.5, bright=0.35):
    """Soft piano voice: sine + decaying harmonics, fast attack, exp decay."""
    s = int(SR * start); n = min(N - s, int(SR * dur))
    for i in range(n):
        tt = i / SR
        env = math.exp(-tt * 3.2) * min(1.0, tt / 0.012)
        w = math.sin(TWO_PI * freq * tt)
        w += bright * math.exp(-tt * 6.0) * math.sin(TWO_PI * 2 * freq * tt)
        w += bright * 0.45 * math.exp(-tt * 9.0) * math.sin(TWO_PI * 3 * freq * tt)
        mix[s + i] += vol * env * w

def pad(freq, start, dur, vol=0.12):
    """Warm string pad: slow-attack sustained sine blend."""
    s = int(SR * start); n = min(N - s, int(SR * dur))
    for i in range(n):
        tt = i / SR
        atk = min(1.0, tt / 0.7)
        rel = min(1.0, max(0.0, (dur - tt) / 1.1))
        env = min(atk, rel)
        w = (math.sin(TWO_PI * freq * tt)
             + 0.5 * math.sin(TWO_PI * freq * 1.005 * tt)
             + 0.3 * math.sin(TWO_PI * 2 * freq * tt))
        mix[s + i] += vol * env * w

# Dmaj add9 pad bed + soft sub bass (Rahman-esque warm underlay)
for f, v in [(146.83, 0.10), (185.00, 0.08), (220.00, 0.09), (329.63, 0.06), (73.42, 0.10)]:
    pad(f, 0.0, 3.4, v)

# Gentle rising melody: D5 F#5 A5 B5 A5 E6 D6
for f, st, d, v in [
    (587.33, 0.15, 1.0, 0.42), (739.99, 0.55, 1.0, 0.40),
    (880.00, 0.95, 1.1, 0.42), (987.77, 1.35, 1.2, 0.44),
    (880.00, 1.80, 1.0, 0.36), (1318.51, 2.15, 1.1, 0.40),
    (1174.66, 2.55, 1.4, 0.46),
]:
    note(f, st, d, v)

# feedback-delay reverb for space
d1 = int(SR * 0.27)
for i in range(d1, N):
    mix[i] += mix[i - d1] * 0.28
for i in range(2 * d1, N):
    mix[i] += mix[i - 2 * d1] * 0.12

# master fade in/out + normalize
fi = int(SR * 0.05); fo = int(SR * 0.8)
for i in range(fi): mix[i] *= i / fi
for i in range(fo): mix[N - 1 - i] *= i / fo
peak = max(abs(x) for x in mix) or 1.0
mix = [x / peak * 0.85 for x in mix]

w = wave.open("app/src/main/res/raw/splash_theme.wav", "wb")
w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
w.writeframes(array.array("h", (int(max(-1, min(1, s)) * 32767) for s in mix)).tobytes())
w.close()
print("splash_theme.wav written", N / SR, "s")
