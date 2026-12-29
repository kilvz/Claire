#!/usr/bin/env python3
"""Rebuild core/src/main/resources/models/catalog.json from models.dev (MIT).

Only the providers Claire ships presets for are kept, keyed by the preset's base URL,
and only the fields Claire fills when a provider's own model list leaves them out:
context window (c), max output tokens (o), image input (v), tool calls (t), reasoning (r).

    python3 tools/models/refresh-catalog.py            # downloads https://models.dev/api.json
    python3 tools/models/refresh-catalog.py api.json   # uses a saved copy
"""
import json
import sys
import urllib.request
from pathlib import Path

# preset base URL (ProviderPresets.kt) -> models.dev provider ids; earlier ids win
PRESETS = {
    "https://api.deepseek.com": ["deepseek"],
    "https://dashscope.aliyuncs.com/compatible-mode/v1": ["alibaba-cn", "alibaba"],
    "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1": ["alibaba-token-plan-cn", "alibaba-cn"],
    "https://api.moonshot.cn/v1": ["moonshotai-cn", "moonshotai"],
    "https://api.moonshot.ai/v1": ["moonshotai"],
    "https://open.bigmodel.cn/api/paas/v4": ["zhipuai"],
    "https://open.bigmodel.cn/api/coding/paas/v4": ["zhipuai-coding-plan", "zhipuai"],
    "https://api.z.ai/api/paas/v4": ["zai"],
    "https://api.siliconflow.cn/v1": ["siliconflow-cn", "siliconflow"],
    "https://ark.cn-beijing.volces.com/api/v3": ["volcengine"],
    "https://ark.cn-beijing.volces.com/api/coding/v3": ["volcengine-coding-plan", "volcengine"],
    "https://api.minimax.cn/v1": ["minimax-cn", "minimax"],
    "https://api.minimax.io/v1": ["minimax", "minimax-cn"],
    "https://api.stepfun.com/v1": ["stepfun"],
    "https://api.xiaomimimo.com/v1": ["xiaomi"],
    "https://tokenhub.tencentmaas.com/v1": ["tencent-tokenhub"],
    "https://openrouter.ai/api/v1": ["openrouter"],
    "https://api.perplexity.ai/v1": ["perplexity-agent", "perplexity"],
    "https://api.orcarouter.ai/v1": ["orcarouter"],
    "https://ai-gateway.vercel.sh/v1": ["vercel"],
    "https://tokenharbor.ai/v1": ["tokenharbor"],
    "https://opencode.ai/inference/go/openai/v1": ["opencode-go"],
    "https://opencode.ai/inference/openai/v1": ["opencode"],
    "https://api.anthropic.com": ["anthropic"],
    "https://generativelanguage.googleapis.com": ["google"],
    "https://api.openai.com/v1": ["openai"],
    "https://api.x.ai/v1": ["xai"],
    "https://api.mistral.ai/v1": ["mistral"],
    "https://api.groq.com/openai/v1": ["groq"],
    "https://api.cerebras.ai/v1": ["cerebras"],
    "https://api.together.xyz/v1": ["togetherai"],
    "https://api.fireworks.ai/inference/v1": ["fireworks-ai"],
    "https://api.deepinfra.com/v1/openai": ["deepinfra"],
    "https://api.tokenfactory.nebius.com/v1": ["nebius"],
    "https://api.sambanova.ai/v1": ["sambanova"],
    "https://api.cohere.ai/compatibility/v1": ["cohere"],
    "https://llm.chutes.ai/v1": ["chutes"],
    "https://router.requesty.ai/v1": ["requesty"],
    "https://integrate.api.nvidia.com/v1": ["nvidia"],
    "https://inference.baseten.co/v1": ["baseten"],
    "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1": ["cloudflare-workers-ai"],
}
# Presets without a models.dev provider (Hyperbolic, Baidu Qianfan, iFlytek Spark, Volcengine Ark Agent Plan)
# have no entry here; their model facts come from the provider's live model list and preset defaults.
OUT = Path(__file__).resolve().parents[2] / "core/src/main/resources/models/catalog.json"


def facts(m):
    f = {}
    limit = m.get("limit") or {}
    for key, short in (("context", "c"), ("output", "o")):
        n = limit.get(key)
        if isinstance(n, int) and not isinstance(n, bool) and n > 0:
            f[short] = n
    inputs = (m.get("modalities") or {}).get("input")
    if isinstance(inputs, list):
        f["v"] = "image" in inputs
    for key, short in (("tool_call", "t"), ("reasoning", "r")):
        if isinstance(m.get(key), bool):
            f[short] = m[key]
    return f


def build(data):
    """models.dev api.json -> {preset base URL: {model id (lowercase): facts}}; earlier provider ids win."""
    out = {}
    for url, ids in PRESETS.items():
        models = {}
        for pid in reversed(ids):
            for mid, m in (data.get(pid) or {}).get("models", {}).items():
                f = facts(m)
                if f:
                    models[mid.lower()] = f
        if models:
            out[url] = dict(sorted(models.items()))
    return out


def main():
    if len(sys.argv) > 1:
        data = json.loads(Path(sys.argv[1]).read_text())
    else:
        req = urllib.request.Request("https://models.dev/api.json", headers={"User-Agent": "catalog-refresh"})
        data = json.load(urllib.request.urlopen(req, timeout=60))
    out = build(data)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    body = {"source": "https://models.dev (MIT)", "providers": out}
    OUT.write_text(json.dumps(body, ensure_ascii=False, separators=(",", ":"), sort_keys=True) + "\n", encoding="utf-8", newline="\n")
    print(f"{OUT}: {sum(len(v) for v in out.values())} models from {len(out)} providers")


if __name__ == "__main__":
    main()
