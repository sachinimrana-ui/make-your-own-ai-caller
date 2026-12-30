// Vercel cron (time in vercel.json, in UTC): emails enquiries and requests that are new or changed since the last email.
import { TIME_ZONE, buildWorkbook, db, deleteOld, ensureTables, secretOk, sendCallNotes } from "../lib/leads.js";

export default async function handler(req, res) {
  if (!secretOk(req.headers.authorization, process.env.CRON_SECRET && `Bearer ${process.env.CRON_SECRET}`))
    return res.status(401).json({ error: "Not allowed" });
  const sql = db();
  await ensureTables(sql);
  await deleteOld(sql).catch((e) => console.error("daily: old data not deleted:", e.message));
  const callNotes = await sendCallNotes(sql).catch((e) => (console.error("daily: call notes failed:", e.message), "failed"));
  const [{ now }] = await sql`select now()::text as now`;
  const rows = await sql`select * from leads
    where (enquiry or follow_up) and not is_test and updated_at <= ${now}::timestamptz and (reported_at is null or updated_at > reported_at)
    order by updated_at desc`;
  if (!rows.length) return res.json({ sent: false, enquiries: 0, callNotes });

  const day = new Date().toLocaleDateString("en-CA", { timeZone: TIME_ZONE });
  const followUps = rows.filter((r) => r.follow_up).length;
  const mail = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: { Authorization: `Bearer ${process.env.RESEND_API_KEY}`, "Content-Type": "application/json" },
    signal: AbortSignal.timeout(30_000),
    body: JSON.stringify({
      from: process.env.MAIL_FROM,
      to: [process.env.REPORT_TO],
      subject: `WhatsApp enquiries and requests ${day}: ${rows.length} new or updated`,
      text: `${rows.length} WhatsApp enquiries or requests are new or updated since the last email. ${followUps} need a follow-up.\n\nThe details are in the attached Excel file. They were collected by the automated WhatsApp assistant, so please check them with the client before acting.`,
      attachments: [{ filename: `whatsapp-enquiries-${day}.xlsx`, content: (await buildWorkbook(rows)).toString("base64") }],
    }),
  });
  if (!mail.ok) {
    // Not marked as reported, so tomorrow's email includes them again.
    console.error("daily: email failed", mail.status, (await mail.text()).slice(0, 300));
    return res.status(502).json({ sent: false, enquiries: rows.length });
  }
  await sql`update leads set reported_at = ${now}::timestamptz where chat = any(${rows.map((r) => r.chat)})`;
  return res.json({ sent: true, enquiries: rows.length, callNotes });
}
