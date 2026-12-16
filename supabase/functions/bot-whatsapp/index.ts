// Shivtej Footwear - WhatsApp chatbot webhook (Supabase Edge Function). Deploy with verify_jwt OFF.
// Off until the WhatsApp business number is connected: the owner turns it on in Chatbot > WhatsApp.
//
// Meta WhatsApp Cloud API calls this URL for every message the shop receives.
//   GET  = Meta's one-time check (returns hub.challenge when the verify token matches)
//   POST = a message; answered with the same rules as Instagram (_shared/bot.ts), logged in the owner app.
// Secrets: META_APP_SECRET, WA_VERIFY_TOKEN, WA_TOKEN, WA_PHONE_ID.

import { allowCustomer, aiAnswer, decide, findProducts, getSettings, graph, graphError, json, log, GRAPH, setStatus, short, tokenDead, validSignature, wantsHindi } from "../_shared/bot.ts";

const VERIFY = Deno.env.get("WA_VERIFY_TOKEN") ?? "";
const WA_TOKEN = Deno.env.get("WA_TOKEN") ?? "";
const WA_PHONE_ID = Deno.env.get("WA_PHONE_ID") ?? "";

async function handleMessage(from: string, text: string): Promise<void> {
  const { settings } = await getSettings();
  const ch = settings?.wa ?? {};
  if (ch.enabled !== true || ch.dm_on !== true) return;
  const ref = short(from);

  if (!(await allowCustomer("whatsapp:" + from))) {
    await log("whatsapp", "reply", "Customer paused", "More than 6 messages in one hour from this customer. No reply until the hour is over.", "throttled", ref);
    return;
  }

  const products = await findProducts();
  const hindi = wantsHindi(text, String(ch.lang ?? "match"));
  const d = decide(text, products, ch, hindi);
  let reply = d.reply;
  let via = "rules";
  let needsYou = d.needsYou;

  if (needsYou && settings?.ai_on === true) {
    const ai = await aiAnswer(text, products, hindi);
    if (ai) { reply = ai; via = "AI"; needsYou = false; }
  }
  if (needsYou) await log("whatsapp", "needs_you", "Question for you", text.slice(0, 300), "needs_you", ref);
  if (!reply) return;

  const r = await graph(`${GRAPH}/${WA_PHONE_ID}/messages`, WA_TOKEN, {
    messaging_product: "whatsapp",
    to: from,
    type: "text",
    text: { body: reply },
  });
  if (r.ok) {
    await log("whatsapp", "reply", `Replied (${via})`, `Customer: ${text.slice(0, 140)}\nBot: ${reply}`, "ok", ref);
    await setStatus("wa", { connected: true, token_ok: true, last_reply_at: new Date().toISOString() });
  } else {
    if (tokenDead(r.data)) await setStatus("wa", { token_ok: false });
    await log("whatsapp", "reply", "Reply failed", graphError(r.data), "failed", ref);
  }
}

Deno.serve(async (req: Request) => {
  const url = new URL(req.url);

  if (req.method === "GET") {
    const ok = url.searchParams.get("hub.mode") === "subscribe" && VERIFY !== "" &&
      url.searchParams.get("hub.verify_token") === VERIFY;
    return ok ? new Response(url.searchParams.get("hub.challenge") ?? "", { status: 200 }) : new Response("forbidden", { status: 403 });
  }
  if (req.method !== "POST") return json(405, { error: "METHOD" });

  const raw = await req.text();
  if (!(await validSignature(raw, req.headers.get("x-hub-signature-256")))) return json(401, { error: "BAD_SIGNATURE" });

  let body: any;
  try { body = JSON.parse(raw); } catch { return json(400, { error: "BAD_JSON" }); }

  for (const entry of body?.entry ?? []) {
    for (const change of entry?.changes ?? []) {
      for (const m of change?.value?.messages ?? []) {
        const from = String(m?.from ?? "");
        if (!from || m?.type !== "text" || !m?.text?.body) continue;
        try {
          await handleMessage(from, String(m.text.body));
        } catch (e) {
          console.error("bot-whatsapp: handling failed", (e as Error).message);
          await log("whatsapp", "error", "Bot error", "Could not handle a message. The owner app shows this in the log.", "failed", short(from)).catch(() => {});
        }
      }
    }
  }
  return json(200, { ok: true });
});
