// Thins the microphone to 16 kHz (the hands-free channel carries nothing above 8 kHz anyway)
// and hands it to the page in 60 ms blocks.
class Mic16k extends AudioWorkletProcessor {
  constructor() { super(); this.step = Math.round(sampleRate / 16000); this.acc = 0; this.k = 0; this.buf = new Int16Array(960); this.n = 0; }
  process(inputs) {
    const ch = inputs[0] && inputs[0][0];
    if (!ch) return true;
    for (let i = 0; i < ch.length; i++) {
      this.acc += ch[i];
      if (++this.k === this.step) {
        const v = this.acc / this.step; this.acc = 0; this.k = 0;
        this.buf[this.n++] = Math.max(-32768, Math.min(32767, Math.round(v * 32768)));
        if (this.n === this.buf.length) { this.port.postMessage(this.buf.slice()); this.n = 0; }
      }
    }
    return true;
  }
}
registerProcessor("mic16k", Mic16k);
