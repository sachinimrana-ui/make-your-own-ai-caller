// Telegram sends the owner's taps here. /start tells a new owner their chat number, needed for OWNER_CHAT_ID.
// GET with the service password connects the bot to this address, so nobody has to handle the bot token.
import { WAIT_S, ownerText, telegram } from "../lib/approvals.js";
import { db, secretOk } from "../lib/leads.js";

const RESULT = {
  approved: "✅ APPROVED. The caller is being told now.",
  rejected: "❌ REJECTED. The caller is being told now.",
  approved_late: "✅ You approved, but too late for the call. Please call back to confirm.",
  rejected_late: "❌ You rejected, after the call had moved on. The caller was told that the team will confirm, so please call back.",
};

export default async function handler(req, res) {
  if (req.method === "GET") {
    if (!secretOk(req.headers["x-api-key"], process.env.REPLY_SECRET)) return res.status(401).json({ error: "Not allowed" });
    try {
      await telegram("setWebhook", {
        url: `https://${process.env.VERCEL_PROJECT_PRODUCTION_URL}/api/telegram`,
        secret_token: process.env.TELEGRAM_SECRET, allowed_updates: ["message", "callback_query"],
      });
      return res.json({ connected: true, ownerSet: Boolean(process.env.OWNER_CHAT_ID) });
    } catch (e) { return res.status(502).json({ error: e.message }); }
  }
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });
  if (!secretOk(req.headers["x-telegram-bot-api-secret-token"], process.env.TELEGRAM_SECRET)) return res.status(401).json({ error: "Not allowed" });
  const { message, callback_query: tap } = req.body ?? {};
  try {
    if (message?.text === "/start" && message.chat?.type === "private")
      await telegram("sendMessage", { chat_id: message.chat.id, text: `Your chat number is ${message.chat.id}` });
    if (tap) {
      const [, answer, id] = /^([ar]):([0-9a-f-]{36})$/.exec(tap.data ?? "") ?? [];
      // Only the owner's own Telegram account counts, wherever the message was forwarded.
      if (!id || String(tap.from?.id) !== process.env.OWNER_CHAT_ID) {
        await telegram("answerCallbackQuery", { callback_query_id: tap.id, text: "Not allowed" });
        return res.json({ ok: true });
      }
      const word = answer === "a" ? "approved" : "rejected";
      const [row] = await db()`update approvals set decided_at = now(),
          status = case when status = 'pending' and at > now() - make_interval(secs => ${WAIT_S}::int) then ${word} else ${`${word}_late`} end
        where id = ${id} and status in ('pending', 'expired') returning status, details`;
      await telegram("answerCallbackQuery", { callback_query_id: tap.id, text: row ? "Saved" : "Already answered" });
      if (row && tap.message) await telegram("editMessageText", {
        chat_id: tap.message.chat.id, message_id: tap.message.message_id, text: `${ownerText(row.details)}\n\n${RESULT[row.status]}`,
      });
    }
  } catch (e) {
    console.error("telegram:", e.message);
    // An error answer makes Telegram send the tap again. A saved tap is not counted twice.
    return res.status(500).json({ ok: false });
  }
  return res.json({ ok: true });
}
