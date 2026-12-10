// BizChefs One — Authenticated Server-Side Telegram Dispatch Edge Function
// Keeps TELEGRAM_BOT_TOKEN strictly server-side (never stored on the Android device).
// Deploy:
//   supabase secrets set TELEGRAM_BOT_TOKEN=<botfather-token>
//   supabase functions deploy telegram-dispatch

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

interface DispatchBody {
  action: "verify_bot" | "send_message" | "fetch_inbox";
  chatId?: string;
  text?: string;
  sinceEpochMs?: number;
}

serve(async (req: Request) => {
  if (req.method !== "POST") {
    return jsonResponse(405, { error: "Method not allowed" });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const supabaseAnonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const botToken = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";

  if (!supabaseUrl || !supabaseAnonKey || !botToken) {
    return jsonResponse(503, { error: "Server Telegram configuration is incomplete." });
  }

  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return jsonResponse(401, { error: "Missing owner Bearer JWT." });
  }

  const supabase = createClient(supabaseUrl, supabaseAnonKey, {
    global: { headers: { Authorization: authHeader } },
  });

  const {
    data: { user },
    error: authError,
  } = await supabase.auth.getUser();

  if (authError || !user) {
    return jsonResponse(401, { error: "Invalid or expired owner JWT." });
  }

  let body: DispatchBody;
  try {
    body = (await req.json()) as DispatchBody;
  } catch {
    return jsonResponse(400, { error: "Invalid JSON payload." });
  }

  if (body.action === "verify_bot") {
    const resp = await fetch(`https://api.telegram.org/bot${botToken}/getMe`);
    const tg = await parseTelegramJson(resp);
    if (!resp.ok || !tg || !tg.ok) {
      return jsonResponse(502, { error: tg?.description ?? "Telegram getMe failed." });
    }
    return jsonResponse(200, {
      ok: true,
      id: tg.result.id,
      username: tg.result.username ?? "bot",
      firstName: tg.result.first_name ?? "BizChefs Bot",
    });
  }

  if (body.action === "fetch_inbox") {
    const since = Number(body.sinceEpochMs ?? 0);
    const { data, error } = await supabase
      .from("telegram_updates_dedup")
      .select("update_id, chat_id, message_id, sender_label, message_text, received_at")
      .eq("owner_id", user.id)
      .gt("received_at", since)
      .order("received_at", { ascending: false })
      .limit(50);
    if (error) {
      return jsonResponse(500, { error: "Failed to read Telegram inbox." });
    }
    return jsonResponse(200, { ok: true, messages: data ?? [] });
  }

  if (body.action === "send_message") {
    const chatId = (body.chatId ?? "").trim();
    const text = (body.text ?? "").trim();
    if (!chatId || !text) {
      return jsonResponse(400, { error: "chatId and text are required." });
    }

    // Verify target chat_id is authorized for this owner
    const { data: authChat } = await supabase
      .from("authorized_telegram_chats")
      .select("chat_id, enabled")
      .eq("owner_id", user.id)
      .eq("chat_id", chatId)
      .eq("enabled", true)
      .maybeSingle();

    if (!authChat) {
      return jsonResponse(403, { error: "Target chat_id is not authorized for this owner." });
    }

    const resp = await fetch(`https://api.telegram.org/bot${botToken}/sendMessage`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ chat_id: chatId, text: text.slice(0, 4096) }),
    });
    const tg = await parseTelegramJson(resp);
    if (!resp.ok || !tg || !tg.ok) {
      return jsonResponse(502, { error: tg?.description ?? "Telegram delivery failed." });
    }

    return jsonResponse(200, {
      ok: true,
      messageId: tg.result.message_id,
      chatId: String(tg.result.chat?.id ?? chatId),
      sentEpochSec: tg.result.date ?? Math.floor(Date.now() / 1000),
    });
  }

  return jsonResponse(400, { error: "Unsupported action." });
});

async function parseTelegramJson(resp: Response): Promise<Record<string, any> | null> {
  try {
    return (await resp.json()) as Record<string, any>;
  } catch {
    return null;
  }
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
