import { timingSafeEqual, createHash } from "node:crypto";
import { neon } from "@neondatabase/serverless";
import ExcelJS from "exceljs";

export const FALLBACK =
  `Thank you for your message. Our team will get back to you shortly.${process.env.OFFICE_PHONE ? ` For anything urgent, please call ${process.env.OFFICE_PHONE}.` : ""}`;

export const FIELDS = ["name", "company", "city", "service", "dates", "callback", "need", "score", "next_step"];
/** How the AI fills the two sales fields; used for calls and WhatsApp. */
export const SALES_FIELDS = {
  score: { type: "string", enum: ["hot", "warm", "cold", ""], description: "hot: wants to buy or book now; warm: a real need but not decided; cold: only asking, or not a fit; empty if not a possible customer" },
  next_step: { type: "string", description: "What the team should do next for this person, in one short English line; empty if nothing" },
};

export const db = () => neon(process.env.DATABASE_URL);

export async function ensureTables(sql) {
  await sql`create table if not exists leads (
    chat text primary key, sender text not null, is_test boolean not null default false,
    enquiry boolean not null default false, follow_up boolean not null default false,
    details jsonb not null default '{}', last_message text not null default '',
    first_at timestamptz not null default now(), updated_at timestamptz not null default now(),
    reported_at timestamptz)`;
  await sql`alter table leads add column if not exists mailed_at timestamptz`;
  await sql`create table if not exists messages (
    id bigserial primary key, chat text not null, message text not null, reply text not null,
    at timestamptz not null default now())`;
  await sql`create index if not exists messages_chat on messages (chat, id desc)`;
  await sql`create table if not exists approvals (
    id uuid primary key default gen_random_uuid(), status text not null default 'pending', details jsonb not null,
    at timestamptz not null default now(), decided_at timestamptz)`;
  await sql`create table if not exists ai_usage (day date not null, kind text not null, n int not null, primary key (day, kind))`;
}

/** A whole number from the settings; missing or wrong values give the default. */
const setting = (name, fallback) => (/^[0-9]+$/.test(process.env[name] ?? "") ? Number(process.env[name]) : fallback);
export const callLimit = () => setting("DAILY_CALL_LIMIT", 100);
export const replyLimit = () => setting("DAILY_REPLY_LIMIT", 500);

/** Counts one paid AI request; false once today's limit (UTC day) is used up. */
export async function withinLimit(sql, kind, max) {
  const count = () => sql`insert into ai_usage (day, kind, n) values (current_date, ${kind}, 1)
    on conflict (day, kind) do update set n = ai_usage.n + 1 returning n`;
  const [{ n }] = await count().catch(async (e) => {
    if (e.code !== "42P01") throw e; // table not made yet; checked only then, because a ringing call cannot wait
    await ensureTables(sql);
    return count();
  });
  return n <= max;
}

/** Deletes customer data that nobody has touched for KEEP_DAYS days. */
export async function deleteOld(sql) {
  const days = Math.max(1, setting("KEEP_DAYS", 90));
  await sql.transaction([
    sql`delete from messages where at < now() - make_interval(days => ${days}::int)`,
    sql`delete from leads where updated_at < now() - make_interval(days => ${days}::int)`,
    sql`delete from approvals where at < now() - make_interval(days => ${days}::int)`,
    sql`delete from ai_usage where day < current_date - 90`,
  ]);
}

// CALL_MAIL_TO can hold several addresses, separated by commas.
const callMailTo = () => (process.env.CALL_MAIL_TO || process.env.REPORT_TO || "").split(",").map((s) => s.trim()).filter(Boolean);

/** One email with the notes of every AI call in rows. */
export function callEmail(rows) {
  const line = (s) => String(s ?? "").replace(/\s+/g, " ").trim();
  const notes = rows.map((r, i) => {
    const d = r.details ?? {};
    const fields = [["Name", d.name], ["Company", d.company], ["City", d.city], ["Service", d.service],
      ["Preferred dates", d.dates], ["Called from", r.sender], ["Callback number", d.callback], ["What they need", d.need], ["Lead", d.score], ["Next step", d.next_step]];
    return `${i + 1}. ${line(d.company) || line(d.name) || r.sender}\n${r.last_message}\n${fields.map(([k, v]) => `${k}: ${line(v) || "not given"}`).join("\n")}`;
  });
  return {
    subject: `Phone calls taken by the AI: ${rows.length} to follow up`,
    text: `${notes.join("\n\n")}\n\nCollected by the automated phone assistant. Please call each client back and check the details before acting.`,
  };
}

export async function sendMail(body) {
  const res = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: { Authorization: `Bearer ${process.env.RESEND_API_KEY}`, "Content-Type": "application/json" },
    signal: AbortSignal.timeout(20_000),
    body: JSON.stringify({ from: process.env.MAIL_FROM, ...body }),
  });
  if (!res.ok) throw new Error(`Resend ${res.status} ${(await res.text()).slice(0, 200)}`);
}

/** The team's daily email: AI calls that are new or changed since the last one. If it fails, they stay for tomorrow. */
export async function sendCallNotes(sql) {
  const [{ now }] = await sql`select now()::text as now`;
  const rows = await sql`select * from leads where chat like 'aicall:%' and not is_test and (enquiry or follow_up)
    and updated_at <= ${now}::timestamptz and (mailed_at is null or updated_at > mailed_at) order by (details->>'score' = 'hot') desc nulls last, updated_at`;
  if (!rows.length) return 0;
  await sendMail({ to: callMailTo(), ...callEmail(rows) });
  await sql`update leads set mailed_at = ${now}::timestamptz where chat = any(${rows.map((r) => r.chat)})`;
  return rows.length;
}

/** Constant-time check; an unset secret never matches. */
export function secretOk(given, expected) {
  if (!expected || typeof given !== "string") return false;
  const h = (s) => createHash("sha256").update(s).digest();
  return timingSafeEqual(h(given), h(expected));
}

/** Starting a voice call only: the test page uses the voice password, the phone app its own service password. */
export const voiceOk = (req) => ["x-voice-password", "x-api-key"].some((h) =>
  secretOk(req.headers[h], process.env.VOICE_PASSWORD) || secretOk(req.headers[h], process.env.REPLY_SECRET));

/** New non-empty values win; a blank never erases what the client already told us. */
export function mergeDetails(old, fresh) {
  const out = { ...old };
  for (const f of FIELDS) {
    const v = typeof fresh?.[f] === "string" ? fresh[f].trim().slice(0, 300) : "";
    if (v) out[f] = v;
  }
  return out;
}

export const TIME_ZONE = process.env.TIME_ZONE || "UTC";
export const localTime = (d) =>
  new Date(d).toLocaleString("en-GB", { timeZone: TIME_ZONE, dateStyle: "medium", timeStyle: "short" });

export async function buildWorkbook(rows) {
  const wb = new ExcelJS.Workbook();
  const ws = wb.addWorksheet("Enquiries", { views: [{ state: "frozen", ySplit: 1 }] });
  ws.columns = [
    ["Last message at", 22], ["First contact", 22], ["Name", 20], ["WhatsApp name or number", 26], ["Company", 28],
    ["City", 18], ["Service", 18], ["Preferred dates", 20], ["Callback number", 18],
    ["What they need", 45], ["Lead", 10], ["Next step", 40], ["Last message", 50], ["Follow-up needed", 18],
  ].map(([header, width]) => ({ header, width }));
  ws.getRow(1).font = { bold: true };
  for (const r of rows) {
    const d = r.details ?? {};
    ws.addRow([
      localTime(r.updated_at), localTime(r.first_at), d.name ?? "", r.sender, d.company ?? "", d.city ?? "", d.service ?? "",
      d.dates ?? "", d.callback ?? "", d.need ?? "", d.score ?? "", d.next_step ?? "", r.last_message, r.follow_up ? "Yes" : "No",
    ]);
  }
  ws.autoFilter = "A1:N1";
  for (const c of [10, 12, 13]) ws.getColumn(c).alignment = { wrapText: true, vertical: "top" };
  return Buffer.from(await wb.xlsx.writeBuffer());
}
