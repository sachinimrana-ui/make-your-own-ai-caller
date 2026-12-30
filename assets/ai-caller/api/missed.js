// The phone app posts its missed calls of the last 2 days; new or changed ones go into the daily Excel.
import { db, ensureTables, localTime, secretOk } from "../lib/leads.js";

export default async function handler(req, res) {
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });
  if (!secretOk(req.headers["x-api-key"], process.env.REPLY_SECRET)) return res.status(401).json({ error: "Not allowed" });
  const calls = req.body?.calls;
  const valid = (c) => /^\+?[0-9]{7,15}$/.test(c?.number) && Number.isFinite(c.at) && c.at > 0 && c.at < 4e12;
  if (!Array.isArray(calls) || !calls.length || calls.length > 200 || !calls.every(valid))
    return res.status(400).json({ error: "Missing or wrong calls" });

  const sql = db();
  await ensureTables(sql);
  const changed = await sql.transaction(calls.map((c) => {
    const name = typeof c.name === "string" ? c.name.trim().slice(0, 100) : "";
    const chat = `${req.body.test === true ? "test:" : ""}call:${c.number.slice(-10)}`;
    const when = localTime(c.at);
    const details = JSON.stringify({ name, callback: c.number, need: "Missed phone call, please call back" });
    // Unchanged calls are left alone, so they are not emailed again.
    return sql`insert into leads (chat, sender, is_test, follow_up, details, last_message)
      values (${chat}, ${name || c.number}, ${req.body.test === true}, ${c.returned !== true}, ${details}::jsonb, ${`Missed call on ${when}`})
      on conflict (chat) do update set sender = excluded.sender, details = excluded.details,
        follow_up = excluded.follow_up, last_message = excluded.last_message, updated_at = now()
      where leads.last_message <> excluded.last_message or leads.follow_up <> excluded.follow_up
      returning chat`;
  }));
  return res.json({ changed: changed.flat().length });
}
