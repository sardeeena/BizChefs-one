// BizChefs One — Verified Server-Side Telegram Webhook Edge Function
// Required Supabase Secrets:
//   supabase secrets set TELEGRAM_BOT_TOKEN=<botfather-token>
//   supabase secrets set TELEGRAM_WEBHOOK_SECRET=<random-32byte-hex-secret>
//   supabase secrets set TELEGRAM_OWNER_UID=<supabase-auth-owner-uuid>
// Configure webhook with Telegram:
//   https://api.telegram.org/bot<TOKEN>/setWebhook?url=https://<PROJECT>.supabase.co/functions/v1/telegram-webhook&secret_token=<TELEGRAM_WEBHOOK_SECRET>

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

interface TelegramUpdate {
  update_id?: number;
  message?: {
    message_id?: number;
    date?: number;
    chat?: { id?: number | string };
    from?: { id?: number | string; username?: string; first_name?: string };
    text?: string;
  };
}

serve(async (req: Request) => {
  if (req.method !== "POST") {
    return jsonResponse(405, { error: "Method not allowed" });
  }

  const webhookSecret = Deno.env.get("TELEGRAM_WEBHOOK_SECRET") ?? "";
  const ownerUid = Deno.env.get("TELEGRAM_OWNER_UID") ?? "";
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

  if (!webhookSecret || !ownerUid || !supabaseUrl || !serviceRoleKey) {
    return jsonResponse(503, { error: "Telegram webhook secrets are not configured on server." });
  }

  // Constant-time secret token verification on X-Telegram-Bot-Api-Secret-Token
  const headerToken = req.headers.get("X-Telegram-Bot-Api-Secret-Token") ?? "";
  if (!timingSafeEqual(headerToken, webhookSecret)) {
    return jsonResponse(401, { error: "Invalid Telegram webhook secret header." });
  }

  let update: TelegramUpdate;
  try {
    update = (await req.json()) as TelegramUpdate;
  } catch {
    return jsonResponse(400, { error: "Malformed JSON payload." });
  }

  const updateId = update.update_id;
  const msg = update.message;
  if (!Number.isSafeInteger(updateId) || !msg || !Number.isSafeInteger(msg.message_id)) {
    return jsonResponse(200, { ignored: true, reason: "Non-message update" });
  }

  const chatId = msg.chat?.id !== undefined ? String(msg.chat.id) : "";
  const text = (msg.text ?? "").trim();
  if (!chatId || !text) {
    return jsonResponse(200, { ignored: true, reason: "Empty chat or text" });
  }

  const supabaseAdmin = createClient(supabaseUrl, serviceRoleKey);

  // Verify chat_id is explicitly authorized in owner's authorized_telegram_chats table
  const { data: authChat, error: authChatErr } = await supabaseAdmin
    .from("authorized_telegram_chats")
    .select("chat_id, enabled")
    .eq("owner_id", ownerUid)
    .eq("chat_id", chatId)
    .eq("enabled", true)
    .maybeSingle();

  if (authChatErr || !authChat) {
    await supabaseAdmin.from("audit_events").insert({
      id: `aud_${crypto.randomUUID().slice(0, 8)}`,
      owner_id: ownerUid,
      actor_id: "telegram_webhook",
      actor_role: "SYSTEM",
      business_id: null,
      action: "TELEGRAM_UNAUTHORIZED_CHAT_BLOCKED",
      outcome: "DENIED",
      details: `Blocked inbound update ${updateId} from unauthorized chat_id ${chatId}`,
      timestamp: Date.now(),
    });
    return jsonResponse(403, { error: "Unauthorized Telegram chat ID." });
  }

  const senderLabel = msg.from?.username
    ? `@${msg.from.username}`
    : (msg.from?.first_name ?? chatId);

  // Duplicate-message protection via PRIMARY KEY (owner_id, update_id) & UNIQUE (owner_id, chat_id, message_id)
  const { error: insertErr } = await supabaseAdmin
    .from("telegram_updates_dedup")
    .insert({
      owner_id: ownerUid,
      update_id: updateId,
      chat_id: chatId,
      message_id: msg.message_id,
      sender_label: senderLabel.slice(0, 120),
      message_text: text.slice(0, 2000),
      direction: "INBOUND",
      received_at: (msg.date ?? Math.floor(Date.now() / 1000)) * 1000,
    });

  if (insertErr) {
    // 23505 = unique_violation (Telegram webhook retry duplicate)
    if (insertErr.code === "23505") {
      return jsonResponse(200, { ok: true, deduplicated: true, updateId });
    }
    return jsonResponse(500, { error: "Failed to persist Telegram update." });
  }

  return jsonResponse(200, { ok: true, deduplicated: false, updateId });
});

function timingSafeEqual(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.length === 0 || ab.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ab.length; i++) {
    diff |= ab[i] ^ bb[i];
  }
  return diff === 0;
}

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}
