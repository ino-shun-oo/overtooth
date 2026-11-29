"""Double teeth-click detector for the earbuds' in-ear microphone (16 kHz).

Measured on this wearer: a teeth click is an 8-22 ms burst, dull (almost nothing above 3 kHz), with a
peak of 0.06-0.17. Speech and coughs last hundreds of ms; a tongue click is longer and bright; chewing,
head movement and the music being played do not reach the microphone at all.

Feed it audio in any block size; it returns True at the second click of a "kachi-kachi".
"""
import numpy as np

SR, HOP = 16000, 32                      # envelope every 2 ms
ON = 0.004                               # envelope level that counts as sound
MERGE_MS, MAX_CLICK_MS = 30, 32          # bursts closer than this are one event; a click is shorter than this
PEAK_MIN, PEAK_MAX = 0.04, 0.45
BRIGHT_MAX = 0.25                        # share of energy above 3 kHz (tongue clicks are ~0.5)
GAP_MIN_MS, GAP_MAX_MS = 150, 650        # spacing of the two clicks
CLEAR_MS = 400                           # no speech-like sound this long before the first click


class ClickDetector:
    def __init__(self):
        self.carry = np.zeros(0)
        self.t = 0                       # samples consumed
        self.cur = None                  # event being built: [start, last_loud, samples]
        self.clicks = []                 # end times (s) of recent clicks
        self.last_other = -9.0           # end time of the last non-click sound
        self.log = []

    def feed(self, x):
        fired = False
        x = np.concatenate([self.carry, np.asarray(x, float)])
        n = len(x) // HOP * HOP
        self.carry = x[n:]
        for k in range(0, n, HOP):
            blk = x[k:k + HOP]
            loud = np.sqrt(np.mean(blk ** 2)) > ON
            now = self.t + k
            if loud:
                if self.cur is None:
                    self.cur = [now, now, []]
                self.cur[1] = now
            if self.cur is not None:
                self.cur[2].append(blk)
                if now - self.cur[1] > MERGE_MS * SR / 1000:
                    fired |= self._close()
        self.t += n
        return fired

    def _close(self):
        start, last, blks = self.cur
        self.cur = None
        seg = np.concatenate(blks)[: last - start + HOP]
        dur = len(seg) / SR * 1000
        peak = float(np.abs(seg).max())
        spec = np.abs(np.fft.rfft(seg * np.hanning(len(seg)), 1024)) ** 2
        bright = float(spec[np.fft.rfftfreq(1024, 1 / SR) >= 3000].sum() / (spec.sum() + 1e-30))
        t0, t1 = start / SR, (last + HOP) / SR
        is_click = dur <= MAX_CLICK_MS and PEAK_MIN <= peak <= PEAK_MAX and bright <= BRIGHT_MAX
        self.log.append((round(t0, 3), round(dur), round(peak, 3), round(bright, 2), is_click))
        if not is_click:
            if peak >= PEAK_MIN or dur > MAX_CLICK_MS:     # a real other sound, not a faint tick
                self.last_other, self.clicks = t1, []
            return False
        if t0 - self.last_other < CLEAR_MS / 1000:
            return False
        self.clicks = [c for c in self.clicks if t0 - c <= GAP_MAX_MS / 1000]
        if self.clicks and t0 - self.clicks[-1] >= GAP_MIN_MS / 1000 - dur / 1000:
            self.clicks = []
            self.last_other = t1                             # a third click right after does not start a new pair
            return True
        self.clicks = [t0]
        return False
