export const START1 = 0x94;
export const START2 = 0xc3;
export const MAX_PAYLOAD = 512;
export const WAKE_BYTES = Uint8Array.from([START1, START1, START1, START1]);

export function encodeFrame(payload) {
  if (payload.length > MAX_PAYLOAD) {
    throw new Error(`Payload ${payload.length} exceeds ${MAX_PAYLOAD} bytes`);
  }
  const out = new Uint8Array(4 + payload.length);
  out[0] = START1;
  out[1] = START2;
  out[2] = (payload.length >> 8) & 0xff;
  out[3] = payload.length & 0xff;
  out.set(payload, 4);
  return out;
}

export class StreamDecoder {
  constructor() {
    this.reset();
  }

  reset() {
    this.state = "start1";
    this.lenHi = 0;
    this.expected = 0;
    this.payload = [];
  }

  offer(bytes) {
    const frames = [];
    for (const value of bytes) {
      switch (this.state) {
        case "start1":
          if (value === START1) this.state = "start2";
          break;
        case "start2":
          if (value === START2) this.state = "lenHi";
          else if (value !== START1) this.state = "start1";
          break;
        case "lenHi":
          this.lenHi = value;
          this.state = "lenLo";
          break;
        case "lenLo":
          this.expected = (this.lenHi << 8) | value;
          if (this.expected > MAX_PAYLOAD) this.state = "start1";
          else if (this.expected === 0) {
            frames.push(new Uint8Array());
            this.state = "start1";
          } else {
            this.payload = [];
            this.state = "payload";
          }
          break;
        case "payload":
          this.payload.push(value);
          if (this.payload.length === this.expected) {
            frames.push(Uint8Array.from(this.payload));
            this.payload = [];
            this.state = "start1";
          }
          break;
        default:
          this.state = "start1";
      }
    }
    return frames;
  }
}
