// Shivtej Footwear - push notifications for the owner app (Supabase Edge Function).
// Called by Supabase Database Webhooks on INSERT into public.staff_pending_bills and public.orders.
// It sends a Firebase Cloud Messaging data message to every owner phone in owner_push_devices.
// Only real events notify: a pending staff bill, or an order that is already Paid.
//
// Secrets: FCM_SERVICE_ACCOUNT (the whole Firebase service account JSON).
// Provided automatically: SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY.

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const SA_JSON = Deno.env.get("FCM_SERVICE_ACCOUNT") ?? "";

const DB = { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}` };

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

function b64url(data: ArrayBuffer | Uint8Array | string): string {
  const bytes = typeof data === "string"
    ? new TextEncoder().encode(data)
    : data instanceof Uint8Array ? data : new Uint8Array(data);
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

// Google OAuth token for the Firebase messaging scope, signed with the service account key.
async function accessToken(sa: { client_email: string; private_key: string }): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = b64url(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey(
    "pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(`${header}.${claims}`));
  const jwt = `${header}.${claims}.${b64url(sig)}`;
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: jwt }),
  });
  const j = await r.json();
  if (!r.ok || !j.access_token) throw new Error("OAUTH " + JSON.stringify(j).slice(0, 200));
  return j.access_token as string;
}

// What to show for each event. null = no notification for this row.
// The staff member's name from staff_app_users. Falls back to "Staff", never the raw id.
async function staffNameOf(staffId: string): Promise<string> {
  try {
    const r = await fetch(
      `${SUPABASE_URL}/rest/v1/staff_app_users?select=name&staff_id=eq.${encodeURIComponent(staffId)}`,
      { headers: DB },
    );
    if (!r.ok) return "Staff";
    const rows = await r.json();
    return rows?.[0]?.name || "Staff";
  } catch {
    return "Staff";
  }
}

export function message(table: string, rec: Record<string, any>, staffName = "Staff"): { title: string; body: string } | null {
  if (table === "staff_pending_bills") {
    if (rec.status !== "pending") return null;
    const count = Array.isArray(rec.items) ? rec.items.length : 0;
    return { title: "Staff bill received", body: `${staffName} sent a bill: ${count} item(s)` };
  }
  if (table === "orders") {
    const paid = String(rec.payment_status ?? "").toLowerCase();
    if (!paid.includes("paid") || paid.includes("unpaid")) return null;
    return { title: "New online order", body: `${rec.id ?? ""} · ₹${rec.total ?? ""}` };
  }
  return null;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json(405, { error: "METHOD" });
  if (!SUPABASE_URL || !SERVICE_KEY || !SA_JSON) return json(500, { error: "CONFIG" });

  let payload: any;
  try { payload = await req.json(); } catch { return json(400, { error: "BAD_JSON" }); }
  if (payload?.type && payload.type !== "INSERT") return json(200, { ok: true, skipped: "not insert" });

  const table = String(payload?.table ?? "");
  const rec = payload?.record ?? {};
  const staffName = table === "staff_pending_bills" && rec.staff_id ? await staffNameOf(String(rec.staff_id)) : "Staff";
  const msg = message(table, rec, staffName);
  if (!msg) return json(200, { ok: true, skipped: true });

  const devices = await fetch(`${SUPABASE_URL}/rest/v1/owner_push_devices?select=token`, { headers: DB });
  if (!devices.ok) return json(500, { error: "DEVICES" });
  const tokens: string[] = (await devices.json()).map((d: any) => d.token);
  if (tokens.length === 0) return json(200, { ok: true, sent: 0 });

  const sa = JSON.parse(SA_JSON);
  const at = await accessToken(sa);
  const url = `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`;

  let sent = 0;
  let removed = 0;
  for (const token of tokens) {
    const r = await fetch(url, {
      method: "POST",
      headers: { Authorization: `Bearer ${at}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        message: { token, data: { title: msg.title, body: msg.body }, android: { priority: "HIGH" } },
      }),
    });
    if (r.ok) { sent++; continue; }
    const err = await r.text();
    if (err.includes("UNREGISTERED")) {
      // the phone uninstalled the app or cleared its token: forget it
      await fetch(`${SUPABASE_URL}/rest/v1/owner_push_devices?token=eq.${encodeURIComponent(token)}`,
        { method: "DELETE", headers: DB });
      removed++;
    }
  }
  return json(200, { ok: true, sent, removed });
});
