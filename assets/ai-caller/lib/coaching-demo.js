// A made-up coaching institute for trying the AI. Used only when DEMO=coaching is set. Copy its shape into business.js.
export const COACHING = {
  name: "Demo Coaching Institute",
  whatWeDo: "A made-up coaching institute, used for testing, that prepares school students for JEE, NEET and board exams.",
  facts: [
    "Opening hours: Monday to Saturday, 9 am to 7 pm.",
    "Classes are offline, at most 30 students in a batch. Medium: Hindi and English.",
    "A new student can sit in one free demo class before paying.",
    "Ask which class the student is in, which exam they prepare for, and who is calling: student or parent.",
  ],
  neverSay: "Never promise marks, a rank or a selection. Never discuss another student.",
  voice: "Start in Hindi mixed with everyday English words. If the caller speaks English, switch to English; always follow the caller's language.",
  currency: "₹",
  items: [
    { id: "jee-year", name: "JEE one-year course", price: 85000, unit: "student" },
    { id: "neet-year", name: "NEET one-year course", price: 80000, unit: "student" },
    { id: "boards-12", name: "Class 12 boards course", price: 30000, unit: "student" },
    { id: "crash-jee", name: "JEE crash course, 45 days", price: 15000, unit: "student" },
    { id: "demo", name: "Free demo class", price: 0, unit: "student" },
  ],
  slots: ["Saturday 11 am", "Saturday 4 pm", "Sunday 11 am"],
};
