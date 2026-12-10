// BizChefs One — Free-Tier Supabase Edge Function with Real Gemini Function Calling
// Deploy on Supabase Free Tier with server-side secret ONLY:
//   supabase secrets set GEMINI_API_KEY=<your-free-ai-studio-key>
//   supabase functions deploy gemini-assistant
// Never place GEMINI_API_KEY in Android source code, Gradle, or APKs.

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const DAILY_FREE_CAP = 50;
// Strictly pinned to eligible free-tier model; never fallback or escalate to paid tiers.
const MODEL_ID = "gemini-3.5-flash-lite";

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

interface GeminiFunctionDeclaration {
  name: string;
  description: string;
  parameters: {
    type: string;
    properties: Record<string, { type: string; description: string }>;
    required: string[];
  };
}

const TOOL_CATALOG: Record<string, GeminiFunctionDeclaration> = {
  create_task: {
    name: "create_task",
    description:
      "Propose creating a new operational task inside the agent's currently scoped business or personal owner scope. Always requires owner confirmation/approval.",
    parameters: {
      type: "object",
      properties: {
        title: {
          type: "string",
          description: "Concise actionable task title (3 to 100 characters).",
        },
        targetBusinessId: {
          type: "string",
          description: "Target business ID matching the authorized scope, or empty for personal scope.",
        },
      },
      required: ["title"],
    },
  },
  summarize_business: {
    name: "summarize_business",
    description: "Summarize current operational tasks and pending approvals for the scoped workspace.",
    parameters: {
      type: "object",
      properties: {
        focusArea: {
          type: "string",
          description: "Operational area to emphasize (e.g. tasks, approvals, risks).",
        },
      },
      required: ["focusArea"],
    },
  },
  list_approvals: {
    name: "list_approvals",
    description: "Request listing pending owner approvals within the authorized business scope.",
    parameters: {
      type: "object",
      properties: {
        scope: {
          type: "string",
          description: "Business ID or 'personal'.",
        },
      },
      required: ["scope"],
    },
  },
};

serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response(null, {
      status: 204,
      headers: {
        "Allow": "POST, OPTIONS",
        "Cache-Control": "no-store",
      },
    });
  }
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

  // Atomically consume 1 request from server-enforced daily free-tier cap before invoking Gemini.
  const { data: nextUsageCount, error: quotaErr } = await supabase.rpc("consume_ai_daily_quota", {
    p_cap: DAILY_FREE_CAP,
  });

  if (quotaErr) {
    return jsonResponse(500, { error: "Quota check failed." });
  }
  if (typeof nextUsageCount !== "number" || nextUsageCount < 0) {
    return jsonResponse(429, {
      error: "Daily free-tier Gemini request cap reached.",
      dailyCap: DAILY_FREE_CAP,
      remainingQuota: 0,
    });
  }

  const isArabic = body.language === "ar";
  const requestedTools = Array.isArray(body.allowedTools)
    ? body.allowedTools.filter((t) => typeof t === "string" && Object.hasOwn(TOOL_CATALOG, t))
    : [];

  const functionDeclarations = requestedTools.map((name) => TOOL_CATALOG[name]);

  const systemInstruction = [
    "You are an AI assistant inside BizChefs One, an owner-controlled personal and multi-business operating system.",
    `Agent Name: ${sanitizeText(body.agentName ?? "Operator", 60)} | Role: ${sanitizeText(body.agentRole ?? "PERSONAL_ASSISTANT", 40)}`,
    `Responsibilities: ${sanitizeText(body.responsibilities ?? "Executive operational assistance", 240)}`,
    `Strict Scope: ${sanitizeText(body.scopeBusinessName ?? "Personal Owner Scope", 80)} (businessId=${sanitizeText(String(body.scopeBusinessId ?? "null"), 64)})`,
    `Telemetry: openTasks=${Number(body.openTaskCount ?? 0)}, pendingApprovals=${Number(body.pendingApprovalCount ?? 0)}.`,
    "Security Rules:",
    "1. Never fabricate financial amounts, bookings, bank balances, or message deliveries.",
    "2. Never cross business isolation boundaries or request tools outside declared functions.",
    "3. Call create_task ONLY when the user explicitly requests creating/adding a task.",
    isArabic ? "4. Respond in clear professional Arabic." : "4. Respond in concise executive English.",
  ].join("\n");

  const geminiRequest: Record<string, unknown> = {
    systemInstruction: { parts: [{ text: systemInstruction }] },
    contents: [{ role: "user", parts: [{ text: prompt }] }],
    generationConfig: {
      temperature: 0.25,
      maxOutputTokens: 700,
    },
  };

  if (functionDeclarations.length > 0) {
    geminiRequest.tools = [{ functionDeclarations }];
    geminiRequest.toolConfig = {
      functionCallingConfig: {
        mode: "AUTO",
      },
    };
  }

  const geminiEndpoint =
    `https://generativelanguage.googleapis.com/v1beta/models/${MODEL_ID}:generateContent`;

  const geminiResp = await fetch(geminiEndpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      // Keep API keys out of URLs, where request logs and proxies may capture them.
      "x-goog-api-key": geminiApiKey,
    },
    body: JSON.stringify(geminiRequest),
  });

  if (geminiResp.status === 429) {
    return jsonResponse(429, { error: "Upstream Gemini free-tier rate limit reached." });
  }
  if (!geminiResp.ok) {
    return jsonResponse(502, { error: `Upstream Gemini error (HTTP ${geminiResp.status}).` });
  }

  const geminiData = await geminiResp.json();
  const parts: Array<Record<string, unknown>> = geminiData?.candidates?.[0]?.content?.parts ?? [];

  const textChunks: string[] = [];
  let proposedTool: Record<string, unknown> | null = null;

  for (const part of parts) {
    if (typeof part.text === "string" && part.text.trim().length > 0) {
      textChunks.push(part.text.trim());
    }
    const fc = part.functionCall as { name?: string; args?: Record<string, unknown> } | undefined;
    if (fc && typeof fc.name === "string" && requestedTools.includes(fc.name)) {
      const args = fc.args ?? {};
      if (fc.name === "create_task") {
        proposedTool = {
          name: "create_task",
          title: sanitizeText(String(args.title ?? prompt), 120),
          targetBusinessId: body.scopeBusinessId ?? sanitizeNullableId(args.targetBusinessId),
        };
      } else {
        proposedTool = {
          name: fc.name,
          args,
        };
      }
    }
  }

  const replyText = textChunks.join("\n").trim() ||
    (proposedTool
      ? (isArabic
        ? "تم إعداد استدعاء الأداة المقترحة بانتظار تأكيد المالك."
        : "Prepared tool call proposal awaiting owner confirmation.")
      : (isArabic ? "تمت المعالجة بنجاح." : "Completed executive briefing."));

  const sanitizedBusinessId = sanitizeNullableId(body.scopeBusinessId);

  // Best-effort immutable audit event in owner's audit log
  await supabase.from("audit_events").insert({
    id: `aud_${crypto.randomUUID().slice(0, 8)}`,
    owner_id: user.id,
    actor_id: sanitizeText(body.agentId ?? user.id, 64),
    actor_role: "OPERATOR",
    business_id: sanitizedBusinessId,
    action: "EDGE_AI_GEMINI_CALL",
    outcome: proposedTool ? `TOOL_PROPOSED_${String(proposedTool.name).toUpperCase()}` : "SUCCESS",
    details: `Model ${MODEL_ID}, quota ${nextUsageCount}/${DAILY_FREE_CAP}`,
    timestamp: Date.now(),
  });

  return jsonResponse(200, {
    model: MODEL_ID,
    replyText,
    proposedTool,
    functionCallingNative: true,
    remainingQuota: Math.max(0, DAILY_FREE_CAP - nextUsageCount),
  });
});

function sanitizeText(raw: string, maxLen: number): string {
  return raw.replace(/[\r\n\t]+/g, " ").trim().slice(0, maxLen);
}

function sanitizeNullableId(val: unknown): string | null {
  if (typeof val !== "string") return null;
  const trimmed = val.trim();
  if (!trimmed || trimmed === "null") return null;
  return trimmed.slice(0, 80);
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
