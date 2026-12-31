// The one file about your business. Edit it, and never put client records or passwords here.
import { COACHING } from "./coaching-demo.js";

const MINE = {
  name: "My Business",
  whatWeDo: "Describe in one or two sentences what you sell or do.",
  facts: ["Opening hours: ...", "Address: ...", "Services: ..."],
  neverSay: "Never promise a date or a result, or discuss another client.",
  voice: "Speak English. If the caller uses another language, switch to it.",
  currency: "₹",
  items: [], // your price list, as in coaching-demo.js; empty = the AI never talks about prices
  slots: [], // times a caller can book
};

export const BUSINESS = process.env.DEMO === "coaching" ? COACHING : MINE;
export const money = (n) => `${BUSINESS.currency}${n.toLocaleString("en-IN")}`;
