import { MeshSession } from "./session.js";
import { SampleRadioLink } from "./sample.js";

const notices = `Ridgelink third-party notices

Ridgelink is licensed under the GNU General Public License v3.0 or later.
Source: https://github.com/notoryxappdev/Notoryx-Ridgelink

Meshtastic® protobuf definitions
https://github.com/meshtastic/protobufs
License: GPL-3.0
The web client speaks the public PhoneAPI using those field layouts.
Firmware is not bundled.

Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.

This project is not affiliated with or endorsed by the Meshtastic project.

The web client uses browser Web Serial and Web Bluetooth APIs. It does not add a third-party JavaScript radio library.
`;

const session = new MeshSession(render);
let selectedChannel = 0;

const statusEl = document.getElementById("status");
const channelsEl = document.getElementById("channels");
const messagesEl = document.getElementById("messages");

document.getElementById("notices").textContent = notices;

document.querySelectorAll("nav button").forEach((button) => {
  button.addEventListener("click", () => {
    document.querySelectorAll("nav button").forEach((item) => item.classList.remove("active"));
    button.classList.add("active");
    document.querySelectorAll(".pane").forEach((pane) => pane.classList.add("hidden"));
    document.getElementById(`pane-${button.dataset.pane}`).classList.remove("hidden");
  });
});

document.getElementById("serial").addEventListener("click", () => run(() => session.connectSerial()));
document.getElementById("ble").addEventListener("click", () => run(() => session.connectBluetooth()));
document.getElementById("sample").addEventListener("click", () => run(() => session.connectSample(SampleRadioLink)));
document.getElementById("disconnect").addEventListener("click", () => run(() => session.disconnect()));

document.getElementById("send-form").addEventListener("submit", (event) => {
  event.preventDefault();
  const draft = document.getElementById("draft");
  const text = draft.value.trim();
  if (!text) return;
  run(async () => {
    await session.sendChannel(selectedChannel, text);
    draft.value = "";
  });
});

document.getElementById("save-owner").addEventListener("click", () => {
  run(() => session.saveOwner(
    document.getElementById("long-name").value.trim(),
    document.getElementById("short-name").value.trim(),
  ));
});

document.getElementById("save-radio").addEventListener("click", () => {
  run(() => session.saveRadio(
    document.getElementById("region").value.trim() || "US",
    document.getElementById("preset").value.trim() || "LONG_FAST",
    Number(document.getElementById("hop").value || 3),
  ));
});

function render(state) {
  statusEl.textContent = state.status;
  channelsEl.replaceChildren();
  const channels = state.channels.length ? state.channels : [{ index: 0, name: "Primary", role: 1 }];
  channels.forEach((channel) => {
    const item = document.createElement("li");
    item.textContent = channel.name || (channel.role === 1 ? "Primary" : `Channel ${channel.index}`);
    if (channel.index === selectedChannel) item.classList.add("active");
    item.addEventListener("click", () => {
      selectedChannel = channel.index;
      render(session.snapshot());
    });
    channelsEl.append(item);
  });

  messagesEl.replaceChildren();
  state.messages
    .filter((message) => message.channel === selectedChannel)
    .forEach((message) => {
      const item = document.createElement("li");
      const node = state.nodes.find((entry) => entry.nodeNum === message.from);
      const who = message.outgoing ? "You" : (node?.displayName || "Node");
      item.textContent = `${who}: ${message.text}`;
      messagesEl.append(item);
    });

  document.getElementById("radio-meta").textContent = state.ready
    ? `Firmware ${state.config.firmwareVersion || "unknown"} · node ${state.myNodeNum ?? "unknown"}`
    : "Connect a radio to load owner and LoRa settings.";
  document.getElementById("long-name").value = state.config.ownerLongName || "";
  document.getElementById("short-name").value = state.config.ownerShortName || "";
  document.getElementById("region").value = state.config.region || "";
  document.getElementById("preset").value = state.config.preset || "";
  document.getElementById("hop").value = state.config.hopLimit || 3;
}

async function run(action) {
  try {
    await action();
  } catch (error) {
    const message = error && error.name === "NotFoundError"
      ? "No radio was selected."
      : (error.message || String(error));
    statusEl.textContent = message;
  }
}
