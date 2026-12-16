// Shivtej Footwear - shared chatbot rules (used by bot-instagram, bot-whatsapp and bot-scheduler).
//
// Safety rules built in:
//  - Prices and stock ALWAYS come from the products table. Never from the AI, never invented.
//  - The optional AI only answers questions the rules do not understand (and never states prices or stock).
//  - Each customer gets at most 6 bot replies an hour, so one person cannot flood the bot.
//  - Every action is written to bot_log. Nothing is deleted.
//  - Webhooks accept only requests signed by Meta (X-Hub-Signature-256 with META_APP_SECRET).
//
// Secrets (set in Supabase > Edge Functions > Secrets): see supabase/owner_update_37_chatbot.sql, setup note.
// Provided automatically: SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY.

export const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
export const WEBSITE = "https://shivtejfootwear.com";
export const GRAPH = "https://graph.facebook.com/v21.0";
const MAX_PER_HOUR = 6;

export function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

/** Calls the Supabase REST API with the service key (bypasses row security, server side only). */
export function db(path: string, init: RequestInit = {}): Promise<Response> {
  const extra = (init.headers ?? {}) as Record<string, string>;
  return fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
    ...init,
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, ...extra },
  });
}

export function short(id: string): string {
  return id.length > 4 ? "..." + id.slice(-4) : id;
}

// ---------------------------------------------------------------- settings, status, log
export async function getSettings(): Promise<{ settings: any; status: any }> {
  const r = await db("bot_settings?id=eq.1&select=settings,status");
  const rows: any[] = r.ok ? await r.json() : [];
  return { settings: rows[0]?.settings ?? {}, status: rows[0]?.status ?? {} };
}

/** Merges one section of the status, e.g. setStatus("ig", { connected: true }). */
export async function setStatus(section: "ig" | "wa", patch: Record<string, unknown>): Promise<void> {
  const { status } = await getSettings();
  const merged = { ...status, [section]: { ...(status?.[section] ?? {}), ...patch } };
  await db("bot_settings?id=eq.1", {
    method: "PATCH",
    headers: { "Content-Type": "application/json", Prefer: "return=minimal" },
    body: JSON.stringify({ status: merged }),
  });
}

export async function log(platform: string, kind: string, title: string, detail: string, result: string, ref = ""): Promise<void> {
  await db("bot_log", {
    method: "POST",
    headers: { "Content-Type": "application/json", Prefer: "return=minimal" },
    body: JSON.stringify({
      platform, kind,
      title: title.slice(0, 160),
      detail: detail.slice(0, 800),
      result,
      ref: ref.slice(0, 80),
    }),
  });
}

// ---------------------------------------------------------------- products
/** Active products with their colours (sizes and live stock) and images. */
export async function findProducts(): Promise<any[]> {
  const r = await db("products?select=id,article,name,brand,price,images,colours&active=not.is.false");
  if (!r.ok) throw new Error("products read failed " + r.status);
  return await r.json();
}

const digits = (s: string) => s.replace(/\D/g, "");

/** Finds the product whose article number appears in the text ("871-3561", "871 3561", "6100"). */
export function articleIn(text: string, products: any[]): any | null {
  const tokens = text.match(/\b\d{3,4}(?:\s*-?\s*\d{3,4})?\b/g) ?? [];
  for (const tok of tokens) {
    const d = digits(tok);
    if (d.length < 3 || d.length > 8) continue;
    const hit = products.find((p) => digits(String(p.article ?? "")) === d);
    if (hit) return hit;
  }
  return null;
}

/** Colours with at least one size in stock, and those sizes. */
export function stockOf(p: any): { colour: string; sizes: string[] }[] {
  const cols: any[] = Array.isArray(p.colours) ? p.colours : [];
  return cols
    .map((c) => ({
      colour: String(c.name ?? c.colour ?? "").trim(),
      sizes: (Array.isArray(c.sizes) ? c.sizes : [])
        .filter((s: any) => Number(s.qty) > 0)
        .map((s: any) => String(s.size).trim()),
    }))
    .filter((c) => c.colour && c.sizes.length > 0);
}

export function totalQty(p: any): number {
  const cols: any[] = Array.isArray(p.colours) ? p.colours : [];
  return cols.reduce((sum, c) => sum + (Array.isArray(c.sizes) ? c.sizes : []).reduce((s: number, z: any) => s + Math.max(0, Number(z.qty) || 0), 0), 0);
}

/** A public JPEG photo (Instagram accepts JPEG only). */
export function firstJpeg(p: any): string | null {
  let imgs = p.images;
  if (typeof imgs === "string") {
    try { imgs = JSON.parse(imgs); } catch { imgs = [imgs]; }
  }
  if (!Array.isArray(imgs)) return null;
  const u = imgs.find((x: any) => typeof x === "string" && x.startsWith("https://") && /\.jpe?g(\?|$)/i.test(x));
  return u ?? null;
}

// ---------------------------------------------------------------- language and rules
/** Hinglish or Hindi words, or Devanagari script. lang: "match" (detect), "hi" (always Hinglish), "en" (always English). */
export function wantsHindi(text: string, lang: string): boolean {
  if (lang === "en") return false;
  if (lang === "hi") return true;
  return /[ऀ-ॿ]/.test(text) ||
    /\b(kya|kitna|kitne|kitni|hai|hain|ji|bhai|chahiye|kahan|kaha|wali|wala|wale|ye|yeh|maal|daam|bata|batao|bhejo|bhejiye|kaise|nahi|milega|milegi|kab|aap|mujhe|dedo|de do)\b/i.test(text);
}

export type Decision = { reply: string | null; needsYou: boolean; intent: string };

/** The fixed rules. ch = the chatbot settings for this platform (ig or wa). */
export function decide(text: string, products: any[], ch: any, hindi: boolean): Decision {
  const t = text.toLowerCase();
  const on = (k: string) => ch?.[k] === true;
  const R = (en: string, hi: string) => (hindi ? hi : en);
  if (!on("dm_on")) return { reply: null, needsYou: false, intent: "off" };

  const p = articleIn(text, products);
  const asksPrice = /(price|rate|kitne|kitna|kitni|daam|cost|₹|\brs\b)/i.test(t);
  const asksStock = /(stock|size|sizes|available|avail|maal|\bmal\b|bacha|bache|milega|milegi|mil jayega|kaun si|kaunsi|konsi|kaunsa|kitne pair)/i.test(t);
  const asksLink = /(website|web site|\bsite\b|link|kahan|kaha|where|\bshop\b|order|buy|kharid|online)/i.test(t);
  const greet = /^(hi+|hello|hey|helo|namaste|namaskar|good (morning|evening|afternoon)|ji)\b/i.test(t.trim());

  if (p) {
    if (asksLink && !asksPrice && !asksStock) {
      if (!on("link_on")) return { reply: null, needsYou: false, intent: "link_off" };
      return { reply: R(`Order online: ${WEBSITE}`, `Online order yahan se karein: ${WEBSITE}`), needsYou: false, intent: "link" };
    }
    if (!on("price_on")) return { reply: null, needsYou: false, intent: "price_off" };
    const lines: string[] = [];
    lines.push(R(`${p.article} ${p.name}: ₹${Math.round(Number(p.price))}`, `${p.article} ka price ₹${Math.round(Number(p.price))} hai`));
    const stock = stockOf(p);
    lines.push(stock.length === 0
      ? R("Out of stock right now.", "Abhi stock mein nahi hai.")
      : R("In stock: ", "Stock mein hai: ") + stock.map((c) => `${c.colour} ${c.sizes.join(", ")}`).join(" | "));
    lines.push(R(`Order online: ${WEBSITE}`, `Online order yahan se karein: ${WEBSITE}`));
    return { reply: lines.join("\n"), needsYou: false, intent: "article" };
  }

  if (greet) {
    return { reply: R(
      "Hi! Welcome to Shivtej Footwear. Send an article number (e.g. 871-3561) for price and stock, or ask about our website.",
      "Namaste! Shivtej Footwear mein swagat hai. Article number bhejiye (jaise 871-3561), price aur stock bata denge.",
    ), needsYou: false, intent: "greet" };
  }

  if (asksLink) {
    if (!on("link_on")) return { reply: null, needsYou: false, intent: "link_off" };
    return { reply: R(`Shop online here: ${WEBSITE}`, `Online shopping yahan se karein: ${WEBSITE}`), needsYou: false, intent: "link" };
  }

  if (asksPrice || asksStock) {
    if (!on("price_on")) return { reply: null, needsYou: false, intent: "price_off" };
    return { reply: R(
      "Please send the article number (e.g. 871-3561) and I will tell you the price and stock.",
      "Article number bhejiye (jaise 871-3561), price aur stock bata denge.",
    ), needsYou: false, intent: "ask_article" };
  }

  // Not understood: a polite holding reply, and the owner is told (unless turned off)
  if (!on("unknown_on")) return { reply: null, needsYou: false, intent: "unknown_off" };
  return { reply: R("Thank you! Our team will reply to you shortly.", "Dhanyavaad! Hamari team jaldi reply karegi."), needsYou: true, intent: "unknown" };
}

/** Optional free AI (Google Gemini free tier, key set by the owner as BOT_AI_KEY). Only for questions the rules did not understand. */
export async function aiAnswer(question: string, products: any[], hindi: boolean): Promise<string | null> {
  const key = Deno.env.get("BOT_AI_KEY") ?? "";
  if (!key) return null;
  const model = Deno.env.get("BOT_AI_MODEL") || "gemini-2.0-flash";
  const catalogue = products.slice(0, 30).map((p) => `${p.article} ${p.name}${p.brand ? " (" + p.brand + ")" : ""}`).join("; ");
  const system = [
    "You are the WhatsApp and Instagram assistant of Shivtej Footwear, a footwear shop in India.",
    `Reply in ${hindi ? "simple Hinglish (Hindi written in English letters, mixed with English)" : "simple English"}, at most 3 short lines, polite.`,
    `Website: ${WEBSITE}.`,
    "NEVER state a price, stock, size availability, delivery time, return or refund policy. For those say the team will reply shortly.",
    "If the customer asks about a product, ask for the article number. Never invent facts.",
    `Shop articles (no prices here): ${catalogue}`,
  ].join("\n");
  try {
    const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": key },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: system }] },
        contents: [{ role: "user", parts: [{ text: question.slice(0, 500) }] }],
        generationConfig: { temperature: 0.3, maxOutputTokens: 200 },
      }),
      signal: AbortSignal.timeout(15000),
    });
    if (!r.ok) return null;
    const j: any = await r.json();
    const text = (j?.candidates?.[0]?.content?.parts ?? []).map((p: any) => p.text ?? "").join("").trim();
    return text.length > 0 && text.length <= 500 ? text : null;
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------- customer limit
/** true = this customer may get a reply now. At most MAX_PER_HOUR replies per customer per hour. */
export async function allowCustomer(key: string): Promise<boolean> {
  const r = await db(`bot_customer?key=eq.${encodeURIComponent(key)}&select=window_start,hits`);
  const row = ((r.ok ? await r.json() : []) as any[])[0];
  const now = Date.now();
  const fresh = !row || now - Date.parse(row.window_start) > 3600_000;
  if (!fresh && row.hits >= MAX_PER_HOUR) return false;
  const windowStart = fresh ? now : Date.parse(row.window_start);
  const hits = fresh ? 1 : row.hits + 1;
  await db("bot_customer?on_conflict=key", {
    method: "POST",
    headers: { "Content-Type": "application/json", Prefer: "resolution=merge-duplicates,return=minimal" },
    body: JSON.stringify({ key, window_start: new Date(windowStart).toISOString(), hits }),
  });
  return true;
}

// ---------------------------------------------------------------- Meta
/** Checks X-Hub-Signature-256 (HMAC-SHA256 of the raw body with the Meta app secret). */
export async function validSignature(raw: string, header: string | null): Promise<boolean> {
  const secret = Deno.env.get("META_APP_SECRET") ?? "";
  if (!secret || !header || !header.startsWith("sha256=")) return false;
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const mac = new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(raw)));
  const hex = [...mac].map((b) => b.toString(16).padStart(2, "0")).join("");
  const given = header.slice(7);
  if (given.length !== hex.length) return false;
  let diff = 0;
  for (let i = 0; i < hex.length; i++) diff |= hex.charCodeAt(i) ^ given.charCodeAt(i);
  return diff === 0;
}

/** Calls the Graph API. form = true sends form data (media), otherwise JSON (messages). */
export async function graph(url: string, token: string, body: Record<string, unknown>, form = false): Promise<{ ok: boolean; data: any }> {
  const headers: Record<string, string> = { Authorization: `Bearer ${token}` };
  let payload: string;
  if (form) {
    headers["Content-Type"] = "application/x-www-form-urlencoded";
    payload = new URLSearchParams(Object.entries(body).map(([k, v]) => [k, String(v)])).toString();
  } else {
    headers["Content-Type"] = "application/json";
    payload = JSON.stringify(body);
  }
  const r = await fetch(url, { method: "POST", headers, body: payload });
  const data = await r.json().catch(() => ({}));
  return { ok: r.ok, data };
}

export const graphError = (data: any): string => String(data?.error?.message ?? "unknown error");
/** Meta error 190 = the access token has expired or was revoked. */
export const tokenDead = (data: any): boolean => data?.error?.code === 190;
