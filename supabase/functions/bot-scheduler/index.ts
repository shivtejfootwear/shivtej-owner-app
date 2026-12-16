// Shivtej Footwear - chatbot scheduler (Supabase Edge Function). Deploy with verify_jwt OFF.
// Called every 10 minutes by pg_cron (see supabase/owner_update_37_chatbot.sql, STEP 5).
//
// Each run:
//  - Instagram feed post (if "Daily product post" is ON): once a day, at the chosen post time.
//    Picks a random product that has stock and a JPEG photo, not posted in the last 14 days.
//  - Instagram story (if "Story posts" is ON): once a day, 3 hours after the post time, a different product.
//  - Stops for the day after 3 failed tries, so a broken token does not spam Meta.
// Times are India time (IST, UTC+5:30).
// Secrets: BOT_CRON_SECRET, IG_ACCESS_TOKEN, IG_BUSINESS_ID.

import { db, findProducts, firstJpeg, getSettings, graph, graphError, json, log, GRAPH, setStatus, tokenDead, totalQty, WEBSITE } from "../_shared/bot.ts";

const CRON_SECRET = Deno.env.get("BOT_CRON_SECRET") ?? "";
const IG_TOKEN = Deno.env.get("IG_ACCESS_TOKEN") ?? "";
const IG_ID = Deno.env.get("IG_BUSINESS_ID") ?? "";
const IST_OFFSET_MS = 330 * 60 * 1000;

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

function toMinutes(hhmm: string): number {
  const [h, m] = hhmm.split(":").map((x) => parseInt(x, 10));
  return (Number.isFinite(h) ? h : 10) * 60 + (Number.isFinite(m) ? m : 0);
}

function caption(p: any): string {
  const brand = p.brand ? ` · ${p.brand}` : "";
  const price = Math.round(Number(p.price) || 0);
  return `${p.name}${brand}\nArticle ${p.article} · ₹${price}\nOrder online: ${WEBSITE}\n\n#shivtejfootwear #footwear #shoes`;
}

/** Product ids posted (feed or story) in the last few days, so the same product is not repeated. */
async function recentIds(days: number): Promise<Set<string>> {
  const since = new Date(Date.now() - days * 86400_000).toISOString();
  const r = await db(`bot_log?platform=eq.instagram&result=eq.ok&kind=in.(post,story)&at=gte.${encodeURIComponent(since)}&select=ref`);
  const rows: any[] = r.ok ? await r.json() : [];
  return new Set(rows.map((x) => String(x.ref)));
}

async function todaysRows(kind: string, dayStartMs: number): Promise<any[]> {
  const since = new Date(dayStartMs).toISOString();
  const r = await db(`bot_log?platform=eq.instagram&kind=eq.${kind}&at=gte.${encodeURIComponent(since)}&select=result,ref`);
  return r.ok ? await r.json() : [];
}

/** One post or story for today, if it is due. Returns a short status text for the run result. */
async function dailyPost(kind: "post" | "story", postTime: string, nowMin: number, dayStartMs: number): Promise<string> {
  const slot = toMinutes(postTime) + (kind === "story" ? 180 : 0);
  if (slot >= 1440) return `${kind}: no slot today`;
  if (nowMin < slot) return `${kind}: not yet`;

  const today = await todaysRows(kind, dayStartMs);
  if (today.some((x) => x.result === "ok")) return `${kind}: done today`;
  if (today.filter((x) => x.result === "failed").length >= 3) return `${kind}: stopped after 3 failures today`;

  const products = await findProducts();
  const recent = await recentIds(14);
  const candidates = products.filter((p) => firstJpeg(p) && totalQty(p) > 0 && !recent.has(String(p.id)));
  if (candidates.length === 0) {
    // logged under the post kind, so the 3-failures-a-day stop applies and it does not repeat every 10 minutes
    await log("instagram", kind, `${kind === "story" ? "Story" : "Post"} not sent`, "No product with stock and a JPEG photo that was not posted in the last 14 days.", "failed");
    return `${kind}: no candidate`;
  }
  const p = candidates[Math.floor(Math.random() * candidates.length)];
  const img = firstJpeg(p)!;
  const title = `${kind === "story" ? "Story" : "Post"}: ${p.name} (${p.article})`;

  const created = await graph(`${GRAPH}/${IG_ID}/media`, IG_TOKEN,
    kind === "story" ? { image_url: img, media_type: "STORIES" } : { image_url: img, caption: caption(p) }, true);
  if (!created.ok || !created.data?.id) {
    if (tokenDead(created.data)) await setStatus("ig", { token_ok: false });
    await log("instagram", kind, title, graphError(created.data), "failed", String(p.id));
    return `${kind}: failed to create`;
  }

  // Instagram needs a short time to process the photo before it can be published
  let ready = false;
  let why = "";
  for (let i = 0; i < 12 && !ready; i++) {
    const s = await fetch(`${GRAPH}/${created.data.id}?fields=status_code`, { headers: { Authorization: `Bearer ${IG_TOKEN}` } });
    const j: any = await s.json().catch(() => ({}));
    if (j.status_code === "FINISHED") ready = true;
    else if (j.status_code === "ERROR" || j.status_code === "EXPIRED") { why = `Instagram status: ${j.status_code}`; break; }
    else await sleep(5000);
  }
  if (!ready) {
    await log("instagram", kind, title, why || "Instagram did not finish processing the photo in time.", "failed", String(p.id));
    return `${kind}: not ready`;
  }

  const pub = await graph(`${GRAPH}/${IG_ID}/media_publish`, IG_TOKEN, { creation_id: created.data.id }, true);
  if (pub.ok) {
    await log("instagram", kind, title, kind === "story" ? "Story published (photo only, Meta does not take a link on this path)." : caption(p).split("\n")[0], "ok", String(p.id));
    await setStatus("ig", { connected: true, token_ok: true, last_post_at: new Date().toISOString() });
    return `${kind}: published`;
  }
  if (tokenDead(pub.data)) await setStatus("ig", { token_ok: false });
  await log("instagram", kind, title, graphError(pub.data), "failed", String(p.id));
  return `${kind}: publish failed`;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json(405, { error: "METHOD" });
  if (!CRON_SECRET || (req.headers.get("x-cron-secret") ?? "") !== CRON_SECRET) return json(401, { error: "BAD_KEY" });
  if (!IG_TOKEN || !IG_ID) return json(200, { ok: true, skipped: "Instagram not configured yet" });

  const { settings } = await getSettings();
  const ig = settings?.ig ?? {};
  // India time, no daylight saving
  const ist = new Date(Date.now() + IST_OFFSET_MS);
  const nowMin = ist.getUTCHours() * 60 + ist.getUTCMinutes();
  const dayStartMs = Date.UTC(ist.getUTCFullYear(), ist.getUTCMonth(), ist.getUTCDate()) - IST_OFFSET_MS;

  const result: string[] = [];
  try {
    if (ig.post_on === true) result.push(await dailyPost("post", String(ig.post_time ?? "10:00"), nowMin, dayStartMs));
    if (ig.story_on === true) result.push(await dailyPost("story", String(ig.post_time ?? "10:00"), nowMin, dayStartMs));
  } catch (e) {
    console.error("bot-scheduler failed", (e as Error).message);
    await log("instagram", "error", "Scheduler error", "The scheduler could not finish. It will try again in 10 minutes.", "failed").catch(() => {});
    return json(500, { ok: false });
  }
  return json(200, { ok: true, result });
});
