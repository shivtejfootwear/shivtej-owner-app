// Shivtej Footwear - Instagram chatbot webhook (Supabase Edge Function). Deploy with verify_jwt OFF.
//
// Meta calls this URL when someone sends a DM (or replies to a story) to the shop's Instagram account.
//   GET  = Meta's one-time check (returns hub.challenge when the verify token matches)
//   POST = a message; the bot answers with the rules in _shared/bot.ts and logs the action.
// Secrets: META_APP_SECRET, IG_VERIFY_TOKEN, IG_ACCESS_TOKEN, IG_BUSINESS_ID.

import { allowCustomer, aiAnswer, decide, findProducts, getSettings, graph, graphError, json, log, GRAPH, setStatus, short, tokenDead, validSignature, wantsHindi } from "../_shared/bot.ts";

const VERIFY = Deno.env.get("IG_VERIFY_TOKEN") ?? "";
const IG_TOKEN = Deno.env.get("IG_ACCESS_TOKEN") ?? "";
const IG_ID = Deno.env.get("IG_BUSINESS_ID") ?? "";

async function handleDm(sender: string, text: string): Promise<void> {
  const { settings } = await getSettings();
  const ch = settings?.ig ?? {};
  if (ch.dm_on !== true) return;
  const ref = short(sender);

  if (!(await allowCustomer("instagram:" + sender))) {
    await log("instagram", "reply", "Customer paused", "More than 6 messages in one hour from this customer. No reply until the hour is over.", "throttled", ref);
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
  if (needsYou) await log("instagram", "needs_you", "Question for you", text.slice(0, 300), "needs_you", ref);
  if (!reply) return;

  const r = await graph(`${GRAPH}/${IG_ID}/messages`, IG_TOKEN, { recipient: { id: sender }, message: { text: reply } });
  if (r.ok) {
    await log("instagram", "reply", `Replied (${via})`, `Customer: ${text.slice(0, 140)}\nBot: ${reply}`, "ok", ref);
    await setStatus("ig", { connected: true, token_ok: true, last_reply_at: new Date().toISOString() });
  } else {
    if (tokenDead(r.data)) await setStatus("ig", { token_ok: false });
    await log("instagram", "reply", "Reply failed", graphError(r.data), "failed", ref);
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
    for (const ev of entry?.messaging ?? []) {
      const sender = String(ev?.sender?.id ?? "");
      const text = ev?.message?.text;
      if (!sender || !text || ev?.message?.is_echo || sender === IG_ID) continue;   // ignore our own messages
      try {
        await handleDm(sender, String(text));
      } catch (e) {
        console.error("bot-instagram: handling failed", (e as Error).message);
        await log("instagram", "error", "Bot error", "Could not handle a message. The owner app shows this in the log.", "failed", short(sender)).catch(() => {});
      }
    }
  }
  // Meta retries when it does not get 200, so always answer 200 for a signed request
  return json(200, { ok: true });
});
