// Used by the voice page during a call: {request, caller} asks the owner, {id} looks for the answer, {id, close: true} stops waiting.
import { approvalsOn, ownerText, readRequest, telegram } from "../lib/approvals.js";
import { callLimit, db, ensureTables, voiceOk, withinLimit } from "../lib/leads.js";

export default async function handler(req, res) {
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });
  if (!voiceOk(req)) return res.status(401).json({ error: "Not allowed" });
  if (!approvalsOn()) return res.status(404).json({ error: "Approvals are not set up" });
  const { id, close, request, caller } = req.body ?? {};
  const sql = db();

  if (id !== undefined) {
    if (!/^[0-9a-f-]{36}$/.test(id)) return res.status(400).json({ error: "Wrong id" });
    // One statement each, so a tap in the same moment either counts or is late, never both.
    if (close === true) await sql`update approvals set status = 'expired' where id = ${id} and status = 'pending'`;
    const [row] = await sql`select status, details from approvals where id = ${id}`;
    return row ? res.json({ status: row.status, details: row.details }) : res.status(404).json({ error: "Unknown request" });
  }

  let details;
  try { details = readRequest(request, caller); } catch (e) { return res.status(400).json({ error: e.message }); }
  await ensureTables(sql);
  if (!(await withinLimit(sql, "approval", callLimit()))) return res.status(429).json({ error: "Too many requests today" });
  const [row] = await sql`insert into approvals (details) values (${JSON.stringify(details)}::jsonb) returning id`;
  try {
    await telegram("sendMessage", {
      chat_id: process.env.OWNER_CHAT_ID,
      text: `📞 On the phone now\n${ownerText(details)}`,
      reply_markup: { inline_keyboard: [[{ text: "✅ Approve", callback_data: `a:${row.id}` }, { text: "❌ Reject", callback_data: `r:${row.id}` }]] },
    });
  } catch (e) {
    console.error("approval: owner not reached:", e.message);
    await sql`update approvals set status = 'expired' where id = ${row.id} and status = 'pending'`;
    return res.status(502).json({ error: "The owner could not be reached" });
  }
  return res.json({ id: row.id });
}
