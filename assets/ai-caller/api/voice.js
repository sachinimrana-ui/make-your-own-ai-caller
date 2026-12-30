// Starts a voice conversation, for the test page and for phone calls.
import { approvalTool, approvalsOn } from "../lib/approvals.js";
import { VOICE_BACKEND, VOICE_GREETING, VOICE_INSTRUCTIONS } from "../lib/instructions.js";
import { callLimit, db, voiceOk, withinLimit } from "../lib/leads.js";

const VOICES = ["nira", "aabha"]; // Hindi, Indian English

export default async function handler(req, res) {
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });
  if (!voiceOk(req)) return res.status(401).json({ error: "Wrong password" });
  const { sdp, voice } = req.body ?? {};
  if (typeof sdp !== "string" || !sdp.trim() || sdp.length > 60_000 || !VOICES.includes(voice))
    return res.status(400).json({ error: "Missing call details" });
  try {
    if (!(await withinLimit(db(), "voice", callLimit()))) return res.status(429).json({ error: "Today's limit for AI calls is reached." });
    const r = await fetch("https://api.openai.com/v1/live/sessions", {
      method: "POST",
      headers: { Authorization: `Bearer ${process.env.OPENAI_API_KEY}`, "Content-Type": "application/json" },
      signal: AbortSignal.timeout(20_000),
      body: JSON.stringify({
        session: {
          model: process.env.VOICE_MODEL || "gpt-live-1.1",
          instructions: VOICE_INSTRUCTIONS,
          audio: { output: { voice } },
          // Without a backend the model waits forever on questions it hands over.
          delegation: { type: "responses", responses: { model: process.env.OPENAI_MODEL || "gpt-6-luna", instructions: VOICE_BACKEND,
            ...(approvalsOn() && { tools: [approvalTool()], parallel_tool_calls: false }) } },
          input: [{ type: "message", role: "developer", content: [{ type: "input_text", text: VOICE_GREETING }] }],
        },
        transport: { type: "webrtc", sdp },
      }),
    });
    if (!r.ok) throw new Error(`OpenAI ${r.status} ${(await r.text()).slice(0, 300)}`);
    return res.json({ sdp: (await r.json()).transport.sdp });
  } catch (e) {
    console.error("voice: could not start:", e.message);
    return res.status(502).json({ error: "The voice service did not start. Please try again." });
  }
}
