import test from "node:test";
import assert from "node:assert/strict";
import { StreamDecoder, encodeFrame, WAKE_BYTES } from "../js/framer.js";
import {
  CONFIG_NONCE,
  concatBytes,
  decodeFromRadio,
  encodeBytes,
  encodeString,
  encodeTextPacket,
  encodeUint,
  encodeWantConfig,
} from "../js/protobuf.js";
import { MeshSession } from "../js/session.js";
import { SampleRadioLink } from "../js/sample.js";

test("stream framing round-trips a payload and ignores wake bytes", () => {
  const payload = Uint8Array.from([1, 2, 3, 4]);
  const framed = encodeFrame(payload);
  const decoder = new StreamDecoder();
  const frames = decoder.offer(Uint8Array.from([...WAKE_BYTES, ...framed]));
  assert.equal(frames.length, 1);
  assert.deepEqual([...frames[0]], [1, 2, 3, 4]);
});

test("want_config uses ToRadio field 3 and nonce 69420", () => {
  const bytes = encodeWantConfig(CONFIG_NONCE);
  assert.deepEqual([...bytes], [0x18, 0xac, 0x9e, 0x04]);
});

test("text packet encodes as ToRadio.packet", () => {
  const bytes = encodeTextPacket({
    from: 0x51d6e001,
    to: 0xffffffff,
    channel: 0,
    text: "hi",
    packetId: 7,
  });
  assert.equal(bytes[0], 0x0a);
  assert.ok(bytes.length > 8);
});

test("sample radio handshake reaches ready and stores channel text", async () => {
  const session = new MeshSession(() => {});
  await session.connectSample(SampleRadioLink);
  await new Promise((resolve) => setTimeout(resolve, 200));
  const state = session.snapshot();
  assert.equal(state.ready, true);
  assert.ok(state.nodes.length >= 1);
  assert.ok(state.channels.length >= 1);
  assert.ok(state.messages.some((message) => message.text.includes("Ridge net")));
  const decoded = decodeFromRadio(Uint8Array.from([0x38, 0xac, 0x9e, 0x04]));
  assert.equal(decoded.configCompleteId, CONFIG_NONCE);
});

test("protobuf names stop at the first NUL", () => {
  const user = concatBytes([
    encodeString(1, "!0000002a"),
    encodeString(2, "Test Node\0IZD leftover"),
    encodeString(3, "TN\0XX"),
  ]);
  const node = encodeBytes(4, concatBytes([
    encodeUint(1, 42),
    encodeBytes(2, user),
  ]));
  const channel = encodeBytes(10, concatBytes([
    encodeUint(1, 0),
    encodeBytes(2, encodeString(3, "Primary\0junk")),
  ]));
  const decodedNode = decodeFromRadio(node);
  const decodedChannel = decodeFromRadio(channel);
  assert.equal(decodedNode.nodeInfo.user.longName, "Test Node");
  assert.equal(decodedNode.nodeInfo.user.shortName, "TN");
  assert.equal(decodedChannel.channel.name, "Primary");
});
