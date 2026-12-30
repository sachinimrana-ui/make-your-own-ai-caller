// During a call the AI can ask the owner to approve a booking or a special price, with two buttons on Telegram.
import { BUSINESS, money } from "./business.js";

/** Taps after this many seconds are "late": the caller has already heard that the team will confirm. The page stops waiting at 30. */
export const WAIT_S = 40;

export const approvalsOn = () =>
  BUSINESS.items.length > 0 && ["TELEGRAM_BOT_TOKEN", "TELEGRAM_SECRET", "OWNER_CHAT_ID"].every((n) => process.env[n]);

export const approvalTool = () => ({
  type: "function",
  name: "ask_owner",
  description: "Asks the owner to approve one booking, order or special price. Nothing is agreed until it returns approved.",
  strict: true,
  parameters: {
    type: "object",
    additionalProperties: false,
    required: ["item", "quantity", "price", "slot", "name"],
    properties: {
      item: { type: "string", enum: BUSINESS.items.map((i) => i.id) },
      quantity: { type: "integer", description: "1 if the caller did not say" },
      price: { type: "number", description: "Price for one that the caller wants. Use the list price unless they asked for a lower one" },
      slot: { type: "string", enum: [...BUSINESS.slots, "none"] },
      name: { type: "string", description: "Caller's name, empty if not given" },
    },
  },
});

/** Checks what the AI sends against our own price list, and works out the total here. The AI's arithmetic is never used. */
export function readRequest(a, caller) {
  const item = BUSINESS.items.find((i) => i.id === a?.item);
  if (!item) throw new Error("not on the price list");
  if (!Number.isInteger(a.quantity) || a.quantity < 1 || a.quantity > 1000) throw new Error("wrong quantity");
  if (!Number.isFinite(a.price) || a.price < 0 || a.price > item.price) throw new Error(`wrong price, the list price is ${item.price}`);
  if (a.slot !== "none" && !BUSINESS.slots.includes(a.slot)) throw new Error("this time is not offered");
  return {
    item: item.name, quantity: a.quantity, price: a.price, listPrice: item.price, total: a.price * a.quantity,
    slot: a.slot === "none" ? "" : a.slot,
    name: String(a.name ?? "").replace(/\s+/g, " ").trim().slice(0, 80),
    caller: /^\+?[0-9]{1,15}$/.test(caller) ? caller : "",
  };
}

export const ownerText = (d) => [
  `${d.name || "A caller"} wants ${d.quantity} × ${d.item}`,
  `Price: ${money(d.price)} each, ${money(d.total)} in total`,
  d.price < d.listPrice && `⚠️ DISCOUNT: list price is ${money(d.listPrice)} each`,
  d.slot && `Time: ${d.slot}`,
  `Caller: ${d.caller || "number hidden"}`,
].filter(Boolean).join("\n");

export async function telegram(method, body) {
  const res = await fetch(`https://api.telegram.org/bot${process.env.TELEGRAM_BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    signal: AbortSignal.timeout(10_000),
    body: JSON.stringify(body),
  });
  if (!res.ok) throw new Error(`Telegram ${method} ${res.status}`); // the address holds the token, so it is never logged
}
