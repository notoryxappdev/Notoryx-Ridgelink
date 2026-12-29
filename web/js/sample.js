import {
  CONFIG_NONCE,
  NODE_INFO_NONCE,
  concatBytes,
  decodeFields,
  decodeFromRadio,
  encodeBytes,
  encodeFixed32,
  encodeString,
  encodeUint,
  fieldBytes,
  fieldVarint,
  unsigned32,
} from "./protobuf.js";

function fromRadio(parts) {
  return concatBytes(parts);
}

function myInfo(nodeNum) {
  return encodeBytes(3, encodeUint(1, nodeNum));
}

function metadata() {
  return encodeBytes(13, concatBytes([
    encodeString(1, "2.5.0-sample"),
    encodeUint(9, 43),
  ]));
}

function user(id, longName, shortName) {
  return concatBytes([
    encodeString(1, id),
    encodeString(2, longName),
    encodeString(3, shortName),
  ]);
}

function nodeInfo(num, longName, shortName) {
  return encodeBytes(4, concatBytes([
    encodeUint(1, num),
    encodeBytes(2, user(`!${num.toString(16).padStart(8, "0")}`, longName, shortName)),
  ]));
}

function channel(index, name, role) {
  const settings = encodeString(3, name);
  return encodeBytes(10, concatBytes([
    encodeUint(1, index),
    encodeBytes(2, settings),
    encodeUint(3, role),
  ]));
}

function loraConfig() {
  const lora = concatBytes([
    encodeUint(1, 1),
    encodeUint(2, 0),
    encodeUint(7, 1),
    encodeUint(8, 3),
  ]);
  return encodeBytes(5, encodeBytes(6, lora));
}

function textPacket(from, to, channelIndex, text, packetId) {
  const data = concatBytes([
    encodeUint(1, 1),
    encodeString(2, text),
  ]);
  const packet = concatBytes([
    encodeFixed32(1, from),
    encodeFixed32(2, to),
    encodeUint(3, channelIndex),
    encodeBytes(4, data),
    encodeFixed32(6, packetId),
  ]);
  return encodeBytes(2, packet);
}

export class SampleRadioLink {
  constructor(onFrame) {
    this.onFrame = onFrame;
    this.myNodeNum = 0x51d6e001;
    this.ownerLong = "Ridgelink Demo";
    this.ownerShort = "RDGE";
    this.kind = "SAMPLE";
  }

  async connect() {
    return;
  }

  async disconnect() {
    return;
  }

  async write(payload) {
    const fields = decodeFields(payload);
    const want = fieldVarint(fields, 3);
    if (want != null && unsigned32(want) === CONFIG_NONCE) {
      this.emitStage1();
      return;
    }
    if (want != null && unsigned32(want) === NODE_INFO_NONCE) {
      this.emitStage2();
      return;
    }
    const packetBytes = fieldBytes(fields, 1);
    if (!packetBytes) return;
    const decoded = decodeFromRadio(concatBytes([encodeBytes(2, packetBytes)])).packet;
    if (!decoded?.decoded) return;
    if (decoded.decoded.portnum === 1) {
      const text = new TextDecoder().decode(decoded.decoded.payload);
      setTimeout(() => {
        this.onFrame(fromRadio([
          textPacket(0xa11ce001, 0xffffffff, decoded.channel, `Echo: ${text}`, 2001),
        ]));
      }, 40);
    }
    if (decoded.decoded.portnum === 6) {
      this.handleAdmin(decoded.decoded.payload);
    }
  }

  emitStage1() {
    this.onFrame(fromRadio([myInfo(this.myNodeNum)]));
    this.onFrame(fromRadio([metadata()]));
    this.onFrame(fromRadio([nodeInfo(this.myNodeNum, this.ownerLong, this.ownerShort)]));
    this.onFrame(fromRadio([channel(0, "Primary", 1)]));
    this.onFrame(fromRadio([channel(1, "Ridge", 2)]));
    this.onFrame(fromRadio([loraConfig()]));
    this.onFrame(fromRadio([encodeUint(7, CONFIG_NONCE)]));
  }

  emitStage2() {
    this.onFrame(fromRadio([myInfo(this.myNodeNum)]));
    this.onFrame(fromRadio([nodeInfo(this.myNodeNum, this.ownerLong, this.ownerShort)]));
    this.onFrame(fromRadio([nodeInfo(0xa11ce001, "Overlook", "OVER")]));
    this.onFrame(fromRadio([nodeInfo(0xb0b00002, "Creek", "CRK")]));
    this.onFrame(fromRadio([encodeUint(7, NODE_INFO_NONCE)]));
    setTimeout(() => {
      this.onFrame(fromRadio([
        textPacket(0xa11ce001, 0xffffffff, 0, "Ridge net is up. Anyone copy?", 1001),
      ]));
    }, 60);
  }

  handleAdmin(payload) {
    const fields = decodeFields(payload);
    if (fieldVarint(fields, 3) != null) {
      const admin = encodeBytes(4, user(`!${this.myNodeNum.toString(16)}`, this.ownerLong, this.ownerShort));
      const data = concatBytes([encodeUint(1, 6), encodeBytes(2, admin)]);
      const packet = concatBytes([
        encodeFixed32(1, this.myNodeNum),
        encodeFixed32(2, this.myNodeNum),
        encodeBytes(4, data),
      ]);
      this.onFrame(fromRadio([encodeBytes(2, packet)]));
    }
    const setOwner = fieldBytes(fields, 32);
    if (setOwner) {
      const userFields = decodeFields(setOwner);
      this.ownerLong = new TextDecoder().decode(fieldBytes(userFields, 2) || new Uint8Array()) || this.ownerLong;
      this.ownerShort = new TextDecoder().decode(fieldBytes(userFields, 3) || new Uint8Array()) || this.ownerShort;
    }
  }
}
