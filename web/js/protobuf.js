const textEncoder = new TextEncoder();
const textDecoder = new TextDecoder();

export function concatBytes(parts) {
  const size = parts.reduce((sum, part) => sum + part.length, 0);
  const out = new Uint8Array(size);
  let offset = 0;
  for (const part of parts) {
    out.set(part, offset);
    offset += part.length;
  }
  return out;
}

export function encodeVarint(value) {
  let n = typeof value === "bigint" ? value : BigInt(value >>> 0);
  const out = [];
  while (n > 0x7fn) {
    out.push(Number((n & 0x7fn) | 0x80n));
    n >>= 7n;
  }
  out.push(Number(n));
  return Uint8Array.from(out);
}

export function encodeKey(field, wire) {
  return encodeVarint((field << 3) | wire);
}

export function encodeUint(field, value) {
  return concatBytes([encodeKey(field, 0), encodeVarint(value)]);
}

export function encodeBool(field, value) {
  return encodeUint(field, value ? 1 : 0);
}

export function encodeBytes(field, bytes) {
  const payload = bytes instanceof Uint8Array ? bytes : Uint8Array.from(bytes);
  return concatBytes([encodeKey(field, 2), encodeVarint(payload.length), payload]);
}

export function encodeString(field, value) {
  return encodeBytes(field, textEncoder.encode(value));
}

export function encodeFixed32(field, value) {
  const buf = new ArrayBuffer(4);
  new DataView(buf).setUint32(0, value >>> 0, true);
  return concatBytes([encodeKey(field, 5), new Uint8Array(buf)]);
}

export function encodeFloat(field, value) {
  const buf = new ArrayBuffer(4);
  new DataView(buf).setFloat32(0, value, true);
  return concatBytes([encodeKey(field, 5), new Uint8Array(buf)]);
}

export function decodeFields(bytes) {
  const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  const fields = [];
  let offset = 0;
  while (offset < view.length) {
    const key = readVarint(view, offset);
    offset = key.offset;
    const field = Number(key.value >> 3n);
    const wire = Number(key.value & 7n);
    if (wire === 0) {
      const value = readVarint(view, offset);
      offset = value.offset;
      fields.push({ field, wire, value: value.value });
    } else if (wire === 1) {
      fields.push({ field, wire, value: view.slice(offset, offset + 8) });
      offset += 8;
    } else if (wire === 2) {
      const len = readVarint(view, offset);
      offset = len.offset;
      const size = Number(len.value);
      fields.push({ field, wire, value: view.slice(offset, offset + size) });
      offset += size;
    } else if (wire === 5) {
      fields.push({ field, wire, value: view.slice(offset, offset + 4) });
      offset += 4;
    } else {
      break;
    }
  }
  return fields;
}

export function firstField(fields, number) {
  return fields.find((item) => item.field === number);
}

export function fieldBytes(fields, number) {
  const item = firstField(fields, number);
  return item && item.wire === 2 ? item.value : null;
}

export function fieldVarint(fields, number) {
  const item = firstField(fields, number);
  return item && item.wire === 0 ? item.value : null;
}

export function fieldFixed32(fields, number) {
  const item = firstField(fields, number);
  if (!item || item.wire !== 5) return null;
  return new DataView(item.value.buffer, item.value.byteOffset, 4).getUint32(0, true);
}

export function fieldFloat(fields, number) {
  const item = firstField(fields, number);
  if (!item || item.wire !== 5) return null;
  return new DataView(item.value.buffer, item.value.byteOffset, 4).getFloat32(0, true);
}

export function fieldString(fields, number) {
  const bytes = fieldBytes(fields, number);
  if (!bytes) return "";
  const text = textDecoder.decode(bytes);
  const end = text.indexOf("\0");
  return (end < 0 ? text : text.slice(0, end)).trim();
}

export function unsigned32(value) {
  if (value == null) return 0;
  return Number(BigInt(value) & 0xffffffffn);
}

function readVarint(view, start) {
  let value = 0n;
  let shift = 0n;
  let offset = start;
  while (offset < view.length) {
    const byte = view[offset++];
    value |= BigInt(byte & 0x7f) << shift;
    if ((byte & 0x80) === 0) break;
    shift += 7n;
  }
  return { value, offset };
}

export const CONFIG_NONCE = 69420;
export const NODE_INFO_NONCE = 69421;
export const BROADCAST = 0xffffffff;
export const TEXT_PORT = 1;
export const ADMIN_PORT = 6;

export function encodeWantConfig(nonce) {
  return encodeUint(3, nonce);
}

export function encodeHeartbeat(nonce = 1) {
  return encodeBytes(7, encodeUint(1, nonce));
}

export function encodeDisconnect() {
  return encodeBool(4, true);
}

export function encodeTextPacket({ from, to, channel, text, packetId, hopLimit = 3 }) {
  const data = concatBytes([
    encodeUint(1, TEXT_PORT),
    encodeString(2, text),
  ]);
  const packet = concatBytes([
    encodeFixed32(1, from),
    encodeFixed32(2, to),
    encodeUint(3, channel),
    encodeBytes(4, data),
    encodeFixed32(6, packetId),
    encodeUint(9, hopLimit),
    encodeBool(10, true),
  ]);
  return encodeBytes(1, packet);
}

export function encodeAdminPacket({ from, to, packetId, admin, wantResponse = false }) {
  const dataParts = [
    encodeUint(1, ADMIN_PORT),
    encodeBytes(2, admin),
  ];
  if (wantResponse) dataParts.push(encodeBool(3, true));
  const packet = concatBytes([
    encodeFixed32(1, from),
    encodeFixed32(2, to),
    encodeBytes(4, concatBytes(dataParts)),
    encodeFixed32(6, packetId),
    encodeUint(9, 3),
    encodeBool(10, true),
  ]);
  return encodeBytes(1, packet);
}

export function encodeGetOwner(passkey = new Uint8Array()) {
  const parts = [encodeBool(3, true)];
  if (passkey.length) parts.push(encodeBytes(101, passkey));
  return concatBytes(parts);
}

export function encodeSetOwner(longName, shortName, passkey = new Uint8Array()) {
  const user = concatBytes([
    encodeString(2, longName),
    encodeString(3, shortName),
  ]);
  const parts = [encodeBytes(32, user)];
  if (passkey.length) parts.push(encodeBytes(101, passkey));
  return concatBytes(parts);
}

export function encodeSetLora({ region, preset, hopLimit, passkey = new Uint8Array() }) {
  const lora = concatBytes([
    encodeBool(1, true),
    encodeUint(2, preset),
    encodeUint(7, region),
    encodeUint(8, hopLimit),
  ]);
  const config = encodeBytes(6, lora);
  const parts = [encodeBytes(34, config)];
  if (passkey.length) parts.push(encodeBytes(101, passkey));
  return concatBytes(parts);
}

export function decodeFromRadio(bytes) {
  const fields = decodeFields(bytes);
  const result = {
    id: unsigned32(fieldVarint(fields, 1)),
    packet: null,
    myNodeNum: null,
    nodeInfo: null,
    config: null,
    configCompleteId: null,
    channel: null,
    metadata: null,
    rebooted: false,
  };
  const packetBytes = fieldBytes(fields, 2);
  if (packetBytes) result.packet = decodeMeshPacket(packetBytes);
  const myInfo = fieldBytes(fields, 3);
  if (myInfo) result.myNodeNum = unsigned32(fieldVarint(decodeFields(myInfo), 1));
  const nodeInfo = fieldBytes(fields, 4);
  if (nodeInfo) result.nodeInfo = decodeNodeInfo(nodeInfo);
  const config = fieldBytes(fields, 5);
  if (config) result.config = decodeConfig(config);
  const complete = fieldVarint(fields, 7);
  if (complete != null) result.configCompleteId = unsigned32(complete);
  const channel = fieldBytes(fields, 10);
  if (channel) result.channel = decodeChannel(channel);
  const metadata = fieldBytes(fields, 13);
  if (metadata) result.metadata = decodeMetadata(metadata);
  const rebooted = fieldVarint(fields, 8);
  if (rebooted != null) result.rebooted = unsigned32(rebooted) !== 0;
  return result;
}

export function decodeMeshPacket(bytes) {
  const fields = decodeFields(bytes);
  const decodedBytes = fieldBytes(fields, 4);
  return {
    from: fieldFixed32(fields, 1) ?? 0,
    to: fieldFixed32(fields, 2) ?? 0,
    channel: unsigned32(fieldVarint(fields, 3)),
    decoded: decodedBytes ? decodeData(decodedBytes) : null,
    id: fieldFixed32(fields, 6) ?? 0,
    rxTime: fieldFixed32(fields, 7),
    rxSnr: fieldFloat(fields, 8),
    hopLimit: unsigned32(fieldVarint(fields, 9)),
  };
}

export function decodeData(bytes) {
  const fields = decodeFields(bytes);
  return {
    portnum: unsigned32(fieldVarint(fields, 1)),
    payload: fieldBytes(fields, 2) || new Uint8Array(),
    wantResponse: unsigned32(fieldVarint(fields, 3)) !== 0,
    requestId: fieldFixed32(fields, 6) ?? 0,
  };
}

export function decodeNodeInfo(bytes) {
  const fields = decodeFields(bytes);
  const userBytes = fieldBytes(fields, 2);
  const positionBytes = fieldBytes(fields, 3);
  return {
    num: unsigned32(fieldVarint(fields, 1)),
    user: userBytes ? decodeUser(userBytes) : null,
    position: positionBytes ? decodePosition(positionBytes) : null,
    snr: fieldFloat(fields, 4),
    lastHeard: fieldFixed32(fields, 5),
  };
}

export function decodeUser(bytes) {
  const fields = decodeFields(bytes);
  return {
    id: fieldString(fields, 1),
    longName: fieldString(fields, 2),
    shortName: fieldString(fields, 3),
    hwModel: unsigned32(fieldVarint(fields, 5)),
  };
}

export function decodePosition(bytes) {
  const fields = decodeFields(bytes);
  const latItem = firstField(fields, 1);
  const lonItem = firstField(fields, 2);
  if (!latItem || !lonItem) return null;
  const lat = new DataView(latItem.value.buffer, latItem.value.byteOffset, 4).getInt32(0, true) / 1e7;
  const lon = new DataView(lonItem.value.buffer, lonItem.value.byteOffset, 4).getInt32(0, true) / 1e7;
  if (lat === 0 && lon === 0) return null;
  return { latitude: lat, longitude: lon };
}

export function decodeConfig(bytes) {
  const fields = decodeFields(bytes);
  const loraBytes = fieldBytes(fields, 6);
  const deviceBytes = fieldBytes(fields, 1);
  return {
    deviceRole: deviceBytes ? unsigned32(fieldVarint(decodeFields(deviceBytes), 1)) : null,
    lora: loraBytes ? decodeLora(loraBytes) : null,
  };
}

export function decodeLora(bytes) {
  const fields = decodeFields(bytes);
  return {
    usePreset: unsigned32(fieldVarint(fields, 1)) !== 0,
    modemPreset: unsigned32(fieldVarint(fields, 2)),
    region: unsigned32(fieldVarint(fields, 7)),
    hopLimit: unsigned32(fieldVarint(fields, 8)),
    txPower: unsigned32(fieldVarint(fields, 10)),
  };
}

export function decodeChannel(bytes) {
  const fields = decodeFields(bytes);
  const settingsBytes = fieldBytes(fields, 2);
  const settings = settingsBytes ? decodeFields(settingsBytes) : [];
  return {
    index: unsigned32(fieldVarint(fields, 1)),
    role: unsigned32(fieldVarint(fields, 3)),
    name: fieldString(settings, 3),
    psk: fieldBytes(settings, 2) || new Uint8Array(),
  };
}

export function decodeMetadata(bytes) {
  const fields = decodeFields(bytes);
  return {
    firmwareVersion: fieldString(fields, 1),
    hwModel: unsigned32(fieldVarint(fields, 9)),
  };
}

export function decodeAdmin(bytes) {
  const fields = decodeFields(bytes);
  const owner = fieldBytes(fields, 4);
  const config = fieldBytes(fields, 6);
  return {
    sessionPasskey: fieldBytes(fields, 101) || new Uint8Array(),
    owner: owner ? decodeUser(owner) : null,
    config: config ? decodeConfig(config) : null,
  };
}

export const REGION_NAMES = {
  0: "UNSET",
  1: "US",
  2: "EU_433",
  3: "EU_868",
  4: "CN",
  5: "JP",
  6: "ANZ",
  7: "KR",
  8: "TW",
  9: "RU",
  10: "IN",
  11: "NZ_865",
  12: "TH",
  13: "LORA_24",
  14: "UA_433",
  15: "UA_868",
  16: "MY_433",
  17: "MY_919",
  18: "SG_923",
};

export const PRESET_NAMES = {
  0: "LONG_FAST",
  1: "LONG_SLOW",
  2: "VERY_LONG_SLOW",
  3: "MEDIUM_SLOW",
  4: "MEDIUM_FAST",
  5: "SHORT_SLOW",
  6: "SHORT_FAST",
  7: "LONG_MODERATE",
  8: "SHORT_TURBO",
};

export function regionNumber(name) {
  const entry = Object.entries(REGION_NAMES).find(([, value]) => value === name);
  return entry ? Number(entry[0]) : 0;
}

export function presetNumber(name) {
  const entry = Object.entries(PRESET_NAMES).find(([, value]) => value === name);
  return entry ? Number(entry[0]) : 0;
}

export function nodeIdHex(nodeNum) {
  return `!${(nodeNum >>> 0).toString(16).padStart(8, "0")}`;
}

export function utf8(bytes) {
  return textDecoder.decode(bytes);
}
