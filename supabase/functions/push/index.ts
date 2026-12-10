// Buddy push: delivers message / Ping / call notifications to phones when the app is closed.
// Called by (1) the database after each new message (x-buddy-secret header) and
//           (2) the app when it starts a call (user's sign-in token).
import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2.45.4";
import webpush from "npm:web-push@3.6.7";

const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
let cfg: Record<string, string> | null = null;
async function config() {
  if (cfg) return cfg;
  const { data, error } = await admin.rpc("push_config");
  if (error) throw error;
  cfg = Object.fromEntries((data as { key: string; value: string }[]).map((r) => [r.key, r.value]));
  webpush.setVapidDetails(cfg.vapid_subject, cfg.vapid_public, cfg.vapid_private);
  return cfg;
}
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { ...cors, "Content-Type": "application/json" } });

const PREVIEW: Record<string, string> = { image: "📷 صورة", video: "🎬 فيديو", audio: "🎤 رسالة صوتية", doc: "📄 مستند", sticker: "✨ ملصق", snap: "👻 سناب", poll: "📊 استطلاع", contact: "👤 جهة اتصال", location: "📍 موقع", reel: "🎞️ ريل", call: "📞 مكالمة" };

async function sendTo(userIds: string[], payload: Record<string, unknown>, urgent: boolean) {
  if (!userIds.length) return 0;
  const { data: subs } = await admin.from("push_subscriptions").select("*").in("user_id", userIds);
  let sent = 0;
  await Promise.all((subs || []).map(async (s) => {
    try {
      await webpush.sendNotification({ endpoint: s.endpoint, keys: { p256dh: s.p256dh, auth: s.auth } }, JSON.stringify(payload), { TTL: urgent ? 60 : 3600, urgency: urgent ? "high" : "normal" });
      sent++;
    } catch (e) {
      const code = (e as { statusCode?: number }).statusCode;
      if (code === 404 || code === 410) await admin.from("push_subscriptions").delete().eq("endpoint", s.endpoint);
    }
  }));
  return sent;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  try {
    const c = await config();
    const body = await req.json();

    // (1) new message, from the database trigger
    if (req.headers.get("x-buddy-secret")) {
      if (req.headers.get("x-buddy-secret") !== c.push_secret) return json({ error: "forbidden" }, 403);
      if (body.type !== "message" || !body.sender_id) return json({ ok: true, skipped: true });
      const { data: chat } = await admin.from("chats").select("id,type,name").eq("id", body.chat_id).maybeSingle();
      if (!chat || chat.type === "channel") return json({ ok: true, skipped: true });
      const { data: members } = await admin.from("chat_members").select("user_id").eq("chat_id", body.chat_id);
      const { data: blocks } = await admin.from("blocks").select("blocker_id").eq("blocked_id", body.sender_id);
      const blocked = new Set((blocks || []).map((b) => b.blocker_id));
      const to = (members || []).map((m) => m.user_id).filter((u) => u !== body.sender_id && !blocked.has(u));
      const { data: sender } = await admin.from("profiles").select("name").eq("id", body.sender_id).maybeSingle();
      const ping = body.msg_type === "ping";
      const name = sender?.name || "Buddy";
      const text = ping ? "🔔 PING!!! يريد انتباهك" : body.msg_type === "text" ? (body.body || "") : (PREVIEW[body.msg_type] || "رسالة جديدة");
      const sent = await sendTo(to, {
        kind: ping ? "ping" : "message", chat: body.chat_id, id: body.id,
        title: chat.type === "group" ? `${name} · ${chat.name || "مجموعة"}` : name, body: text,
      }, ping);
      return json({ ok: true, sent });
    }

    // (2) incoming call, from the caller's app
    const token = (req.headers.get("authorization") || "").replace(/^Bearer\s+/i, "");
    const { data: u } = await admin.auth.getUser(token);
    if (!u?.user) return json({ error: "unauthorized" }, 401);
    if (body.type === "call" && body.to) {
      const { data: isContact } = await admin.from("contacts").select("owner_id").eq("owner_id", body.to).eq("other_id", u.user.id).maybeSingle();
      if (!isContact) return json({ error: "not a contact" }, 403);
      const { data: me } = await admin.from("profiles").select("name").eq("id", u.user.id).maybeSingle();
      const sent = await sendTo([body.to], { kind: "call", from: u.user.id, call: body.id, title: me?.name || "Buddy", body: body.kind === "video" ? "🎥 مكالمة فيديو واردة" : "📞 مكالمة صوتية واردة" }, true);
      return json({ ok: true, sent });
    }
    return json({ error: "bad request" }, 400);
  } catch (e) {
    return json({ error: String((e as Error).message || e) }, 500);
  }
});
