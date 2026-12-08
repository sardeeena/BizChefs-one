// BizChefs One — Free-Tier Supabase Edge Function (Gemini 2.5 Flash)
// Deploy with Supabase CLI / Dashboard using server-side secret:
//   supabase secrets set GEMINI_API_KEY=<your-free-ai-studio-key>
// Never place GEMINI_API_KEY in Android source code, Gradle, or APKs.

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const DAILY_FREE_CAP = 50;
const MODEL_ID = "gemini-2.5-flash";

interface EdgeRequestBody {
  prompt: string;
  language?: string;
  agentId?: string;
  agentName?: string;
  agentRole?: string;
  responsibilities?: string;
  scopeBusinessId?: string | null;
  scopeBusinessName?: string;
  openTaskCount?: number;
  pendingApprovalCount?: number;
  allowedTools?: string[];
}

serve(async (req: Request) => {
  if (req.method !== "POST") {
    return jsonResponse(405, { error: "Method not allowed" });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const supabaseAnonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const geminiApiKey = Deno.env.get("GEMINI_API_KEY") ?? "";

  if (!supabaseUrl || !supabaseAnonKey) {
    return jsonResponse(500, { error: "Supabase environment is not configured." });
  }
  if (!geminiApiKey) {
    return jsonResponse(503, { error: "GEMINI_API_KEY secret is missing on server." });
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
    return jsonResponse(401, { error: "Invalid or expired owner session JWT." });
  }

  // Enforce per-owner daily free-tier request cap
  const today = new Date().toISOString().slice(0, 10);
  const { data: usageRow } = await supabase
    .from("ai_daily_usage")
    .select("request_count")
    .eq("owner_id", user.id)
    .eq("usage_day", today)
    .maybeSingle();

  const currentCount = usageRow?.request_count ?? 0;
  if (currentCount >= DAILY_FREE_CAP) {
    return jsonResponse(429, {
      error: "Daily free-tier Gemini request cap reached.",
      dailyCap: DAILY_FREE_CAP,
      requestsUsedToday: currentCount,
    });
  }

  let body: EdgeRequestBody;
  try {
    body = (await req.json()) as EdgeRequestBody;
  } catch {
    return jsonResponse(400, { error: "Invalid JSON request body." });
  }

  const prompt = (body.prompt ?? "").trim();
  if (!prompt || prompt.length > 4000) {
    return jsonResponse(400, { error: "Prompt must be 1–4000 characters." });
  }

  const isArabic = body.language === "ar";
  const allowedTools = Array.isArray(body.allowedTools) ? body.allowedTools : [];

  const systemInstruction = [
    "You are an AI assistant inside BizChefs One, an owner-controlled personal and multi-business operating system.",
    `Agent Name: ${body.agentName ?? "Operator"} | Role: ${body.agentRole ?? "PERSONAL_ASSISTANT"}`,
    `Responsibilities: ${body.responsibilities ?? "Executive operational assistance"}`,
    `Strict Scope: ${body.scopeBusinessName ?? "Personal Owner Scope"} (businessId=${body.scopeBusinessId ?? "null"})`,
    `Telemetry: openTasks=${body.openTaskCount ?? 0}, pendingApprovals=${body.pendingApprovalCount ?? 0}.`,
    `Allowed Tools: ${allowedTools.join(", ") || "none"}.`,
    "Rules:",
    "1. Never fabricate financial amounts, bookings, bank balances, or message deliveries.",
    "2. Never cross business isolation boundaries.",
    "3. Respond strictly as JSON with keys: replyText (string) and optional proposedTool ({ name, title, targetBusinessId }).",
    "4. Only propose proposedTool.name='create_task' when the user asks to create/add a task AND 'create_task' is in Allowed Tools.",
    isArabic ? "5. Write replyText in clear professional Arabic." : "5. Write replyText in concise executive English.",
  ].join("\n");

  const geminiEndpoint =
    `https://generativelanguage.googleapis.com/v1beta/models/${MODEL_ID}:generateContent?key=${encodeURIComponent(geminiApiKey)}`;

  const geminiResp = await fetch(geminiEndpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: systemInstruction }] },
      contents: [{ role: "user", parts: [{ text: prompt }] }],
      generationConfig: {
        temperature: 0.3,
        maxOutputTokens: 700,
        responseMimeType: "application/json",
      },
    }),
  });

  if (geminiResp.status === 429) {
    return jsonResponse(429, { error: "Upstream Gemini free-tier rate limit reached." });
  }
  if (!geminiResp.ok) {
    const errText = await geminiResp.text();
    return jsonResponse(502, { error: `Upstream AI error (${geminiResp.status})`, details: errText.slice(0, 200) });
  }

  const geminiData = await geminiResp.json();
  const rawText = geminiData?.candidates?.[0]?.content?.parts?.[0]?.text ?? "{}";

  // Record incremented daily usage
  await supabase.from("ai_daily_usage").upsert({
    owner_id: user.id,
    usage_day: today,
    request_count: currentCount + 1,
    updated_at: new Date().toISOString(),
  });

  let parsed: { replyText?: string; proposedTool?: Record<string, unknown> | null } = {};
  try {
    parsed = JSON.parse(rawText);
  } catch {
    parsed = { replyText: rawText };
  }

  return jsonResponse(200, {
    model: MODEL_ID,
    replyText: parsed.replyText ?? rawText,
    proposedTool: parsed.proposedTool ?? null,
    remainingQuota: Math.max(0, DAILY_FREE_CAP - (currentCount + 1)),
  });
});

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" },
  });
}
