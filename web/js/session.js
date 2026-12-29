import { StreamDecoder, WAKE_BYTES, encodeFrame } from "./framer.js";
import {
  ADMIN_PORT,
  BROADCAST,
  CONFIG_NONCE,
  NODE_INFO_NONCE,
  PRESET_NAMES,
  REGION_NAMES,
  TEXT_PORT,
  decodeAdmin,
  decodeFromRadio,
  encodeAdminPacket,
  encodeDisconnect,
  encodeGetOwner,
  encodeHeartbeat,
  encodeSetLora,
  encodeSetOwner,
  encodeTextPacket,
  encodeWantConfig,
  nodeIdHex,
  presetNumber,
  regionNumber,
  utf8,
} from "./protobuf.js";

const SERVICE = "6ba1b218-15a8-461f-9fa8-5dcae273eafd";
const TORADIO = "f75c76d2-129e-4dad-a1dd-7866124401e7";
const FROMRADIO = "2c55e69e-4993-11ed-b878-0242ac120002";
const FROMNUM = "ed9da18c-a800-4f66-a670-aa7547e34453";

export class MeshSession {
  constructor(onChange) {
    this.onChange = onChange;
    this.resetState();
  }

  resetState() {
    this.link = null;
    this.framed = false;
    this.ready = false;
    this.stage = "idle";
    this.myNodeNum = null;
    this.nodes = new Map();
    this.channels = [];
    this.messages = [];
    this.passkey = new Uint8Array();
    this.config = {
      ownerLongName: "",
      ownerShortName: "",
      region: "UNSET",
      preset: "LONG_FAST",
      hopLimit: 3,
      firmwareVersion: "",
      hardwareModel: "",
    };
    this.status = "Not connected";
    this.packetId = (Date.now() & 0x7fffffff) >>> 0;
  }

  snapshot() {
    return {
      ready: this.ready,
      status: this.status,
      myNodeNum: this.myNodeNum,
      nodes: [...this.nodes.values()],
      channels: this.channels,
      messages: this.messages,
      config: this.config,
    };
  }

  emit() {
    this.onChange(this.snapshot());
  }

  async connectSerial() {
    if (!navigator.serial) throw new Error("Web Serial needs a Chromium browser on HTTPS or localhost.");
    if (this.link) await this.disconnect();
    this.status = "Choose a USB serial port";
    this.emit();
    const port = await navigator.serial.requestPort();
    await port.open({ baudRate: 115200 });
    const decoder = new StreamDecoder();
    const writer = port.writable.getWriter();
    const reader = port.readable.getReader();
    this.framed = true;
    this.link = {
      kind: "USB",
      write: async (payload) => writer.write(encodeFrame(payload)),
      close: async () => {
        try { await reader.cancel(); } catch (_) {}
        try { writer.releaseLock(); } catch (_) {}
        try { await port.close(); } catch (_) {}
      },
    };
    this.status = "USB serial open";
    this.emit();
    this.readSerial(reader, decoder);
    await this.link.write(WAKE_BYTES);
    await this.startHandshake();
  }

  async readSerial(reader, decoder) {
    try {
      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        if (!value) continue;
        for (const frame of decoder.offer(value)) {
          if (frame.length) this.handleFrame(frame);
        }
      }
    } catch (error) {
      this.status = error.message || "USB serial closed";
      this.ready = false;
      this.emit();
    }
  }

  async connectBluetooth() {
    if (!navigator.bluetooth) throw new Error("Web Bluetooth needs a Chromium browser on HTTPS or localhost.");
    if (this.link) await this.disconnect();
    this.status = "Choose a Bluetooth radio";
    this.emit();
    const device = await navigator.bluetooth.requestDevice({
      filters: [{ services: [SERVICE] }],
      optionalServices: [SERVICE],
    });
    const server = await device.gatt.connect();
    const service = await server.getPrimaryService(SERVICE);
    const toRadio = await service.getCharacteristic(TORADIO);
    const fromRadio = await service.getCharacteristic(FROMRADIO);
    const fromNum = await service.getCharacteristic(FROMNUM);
    this.framed = false;
    this.link = {
      kind: "BLE",
      write: async (payload) => toRadio.writeValue(payload),
      close: async () => {
        try { device.gatt.disconnect(); } catch (_) {}
      },
      drain: async () => {
        while (true) {
          const value = await fromRadio.readValue();
          if (!value.byteLength) break;
          this.handleFrame(new Uint8Array(value.buffer, value.byteOffset, value.byteLength));
        }
      },
    };
    fromNum.addEventListener("characteristicvaluechanged", () => {
      this.link.drain().catch(() => {});
    });
    await fromNum.startNotifications();
    this.status = `Bluetooth connected to ${device.name || "radio"}`;
    this.emit();
    await this.startHandshake();
    await this.link.drain();
  }

  async connectSample(SampleRadioLink) {
    this.framed = false;
    const radio = new SampleRadioLink((frame) => this.handleFrame(frame));
    this.link = {
      kind: "SAMPLE",
      write: (payload) => radio.write(payload),
      close: () => radio.disconnect(),
    };
    this.status = "Sample mesh connected";
    this.emit();
    await this.startHandshake();
  }

  async disconnect() {
    if (this.link) {
      try { await this.write(encodeDisconnect()); } catch (_) {}
      try { await this.link.close(); } catch (_) {}
    }
    this.resetState();
    this.emit();
  }

  async startHandshake() {
    this.stage = "config";
    this.ready = false;
    this.status = "Reading radio config";
    this.emit();
    await this.write(encodeWantConfig(CONFIG_NONCE));
  }

  async sendChannel(channel, text) {
    if (!this.ready || this.myNodeNum == null) throw new Error("Radio is not ready");
    const packetId = this.nextPacketId();
    await this.write(encodeTextPacket({
      from: this.myNodeNum,
      to: BROADCAST,
      channel,
      text,
      packetId,
      hopLimit: this.config.hopLimit || 3,
    }));
    this.messages.push({
      id: `${packetId}`,
      channel,
      from: this.myNodeNum,
      text,
      outgoing: true,
    });
    this.emit();
  }

  async saveOwner(longName, shortName) {
    if (!this.ready || this.myNodeNum == null) throw new Error("Radio is not ready");
    await this.write(encodeAdminPacket({
      from: this.myNodeNum,
      to: this.myNodeNum,
      packetId: this.nextPacketId(),
      admin: encodeSetOwner(longName, shortName, this.passkey),
    }));
    this.config.ownerLongName = longName;
    this.config.ownerShortName = shortName;
    this.emit();
  }

  async saveRadio(region, preset, hopLimit) {
    if (!this.ready || this.myNodeNum == null) throw new Error("Radio is not ready");
    await this.write(encodeAdminPacket({
      from: this.myNodeNum,
      to: this.myNodeNum,
      packetId: this.nextPacketId(),
      admin: encodeSetLora({
        region: regionNumber(region),
        preset: presetNumber(preset),
        hopLimit,
        passkey: this.passkey,
      }),
    }));
    this.config.region = region;
    this.config.preset = preset;
    this.config.hopLimit = hopLimit;
    this.emit();
  }

  async write(payload) {
    if (!this.link) throw new Error("No radio link");
    await this.link.write(payload);
  }

  nextPacketId() {
    this.packetId = (this.packetId + 1) >>> 0;
    if (this.packetId === 0) this.packetId = 1;
    return this.packetId;
  }

  handleFrame(bytes) {
    const msg = decodeFromRadio(bytes);
    if (msg.myNodeNum != null) this.myNodeNum = msg.myNodeNum;
    if (msg.metadata) {
      this.config.firmwareVersion = msg.metadata.firmwareVersion;
      this.config.hardwareModel = String(msg.metadata.hwModel);
    }
    if (msg.nodeInfo) this.ingestNode(msg.nodeInfo);
    if (msg.config?.lora) {
      this.config.region = REGION_NAMES[msg.config.lora.region] || "UNSET";
      this.config.preset = PRESET_NAMES[msg.config.lora.modemPreset] || "LONG_FAST";
      this.config.hopLimit = msg.config.lora.hopLimit || 3;
    }
    if (msg.channel) {
      this.channels = this.channels.filter((item) => item.index !== msg.channel.index).concat([msg.channel]);
      this.channels.sort((a, b) => a.index - b.index);
    }
    if (msg.configCompleteId != null) this.onConfigComplete(msg.configCompleteId);
    if (msg.packet) this.ingestPacket(msg.packet);
    if (msg.rebooted) {
      this.ready = false;
      this.status = "Radio rebooted";
    }
    this.emit();
  }

  async onConfigComplete(nonce) {
    if (this.stage === "config" && nonce === CONFIG_NONCE) {
      this.stage = "nodes";
      this.status = "Reading node database";
      this.emit();
      await this.write(encodeHeartbeat(1));
      await this.write(encodeWantConfig(NODE_INFO_NONCE));
      if (this.link?.drain) await this.link.drain();
      return;
    }
    if (this.stage === "nodes") {
      this.stage = "ready";
      this.ready = true;
      this.status = "Radio ready";
      if (this.myNodeNum != null) {
        await this.write(encodeAdminPacket({
          from: this.myNodeNum,
          to: this.myNodeNum,
          packetId: this.nextPacketId(),
          admin: encodeGetOwner(this.passkey),
          wantResponse: true,
        }));
        if (this.link?.drain) await this.link.drain();
      }
      this.emit();
    }
  }

  ingestNode(info) {
    const existing = this.nodes.get(info.num) || {
      nodeNum: info.num,
      userId: nodeIdHex(info.num),
      longName: "",
      shortName: "",
    };
    const user = info.user;
    const node = {
      ...existing,
      userId: user?.id || existing.userId,
      longName: user?.longName || existing.longName,
      shortName: user?.shortName || existing.shortName,
      snr: info.snr ?? existing.snr,
      lastHeard: info.lastHeard ?? existing.lastHeard,
      position: info.position || existing.position,
      isLocal: this.myNodeNum != null && info.num === this.myNodeNum,
    };
    node.displayName = node.longName || node.shortName || node.userId;
    this.nodes.set(info.num, node);
    if (node.isLocal) {
      this.config.ownerLongName = node.longName;
      this.config.ownerShortName = node.shortName;
    }
  }

  ingestPacket(packet) {
    if (!packet.decoded) return;
    if (packet.decoded.portnum === TEXT_PORT) {
      this.messages.push({
        id: `${packet.id}`,
        channel: packet.channel,
        from: packet.from,
        text: utf8(packet.decoded.payload),
        outgoing: false,
      });
    }
    if (packet.decoded.portnum === ADMIN_PORT) {
      const admin = decodeAdmin(packet.decoded.payload);
      if (admin.sessionPasskey.length) this.passkey = admin.sessionPasskey;
      if (admin.owner) {
        this.config.ownerLongName = admin.owner.longName;
        this.config.ownerShortName = admin.owner.shortName;
      }
      if (admin.config?.lora) {
        this.config.region = REGION_NAMES[admin.config.lora.region] || this.config.region;
        this.config.preset = PRESET_NAMES[admin.config.lora.modemPreset] || this.config.preset;
        this.config.hopLimit = admin.config.lora.hopLimit || this.config.hopLimit;
      }
    }
  }
}
