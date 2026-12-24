"""OpenAI 兼容 Chat Completions。Key 只用于请求头，不写日志。"""

from __future__ import annotations

import json
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


def request_timeout(spec: dict[str, Any], *, default_ms: int = 60000, floor: int = 20, cap: int = 90) -> float:
    try:
        timeout_ms = int(spec.get("timeoutMs") or default_ms)
    except (TypeError, ValueError):
        timeout_ms = default_ms
    return min(cap, max(floor, timeout_ms / 1000.0))


def extract_usage(raw: dict[str, Any] | None) -> dict[str, int]:
    usage = (raw or {}).get("usage") or {}
    prompt = int(usage.get("prompt_tokens") or usage.get("input_tokens") or 0)
    completion = int(usage.get("completion_tokens") or usage.get("output_tokens") or 0)
    total = int(usage.get("total_tokens") or (prompt + completion))
    return {"promptTokens": prompt, "completionTokens": completion, "totalTokens": total}


def add_usage(left: dict[str, int], right: dict[str, int]) -> dict[str, int]:
    return {
        "promptTokens": int(left.get("promptTokens") or 0) + int(right.get("promptTokens") or 0),
        "completionTokens": int(left.get("completionTokens") or 0) + int(right.get("completionTokens") or 0),
        "totalTokens": int(left.get("totalTokens") or 0) + int(right.get("totalTokens") or 0),
    }


def chat_json(spec: dict[str, Any], user_content: str) -> tuple[dict[str, Any], dict[str, int]]:
    base = str(spec.get("baseUrl") or "").rstrip("/")
    model = str(spec.get("model") or "").strip()
    api_key = str(spec.get("apiKey") or "").strip()
    if not base or not model or not api_key:
        raise RuntimeError("模型配置不完整")
    timeout = request_timeout(spec, default_ms=60000, floor=20, cap=120)
    messages = [
        {
            "role": "system",
            "content": "只输出 JSON 对象，不要 Markdown。",
        },
        {"role": "user", "content": user_content},
    ]
    payload = {
        "model": model,
        "messages": messages,
        "temperature": 0.1,
    }
    use_json_mode = spec.get("jsonMode") is None or int(spec.get("jsonMode") or 0) == 1
    try:
        if use_json_mode:
            payload["response_format"] = {"type": "json_object"}
        raw = _post(base + "/chat/completions", api_key, payload, timeout, spec.get("extraHeaders"))
    except RuntimeError as exc:
        if use_json_mode and "HTTP 4" in str(exc):
            payload.pop("response_format", None)
            raw = _post(base + "/chat/completions", api_key, payload, timeout, spec.get("extraHeaders"))
        else:
            raise
    content = _message_content(raw)
    return _parse_json_object(content), extract_usage(raw)


def _post(url: str, api_key: str, payload: dict[str, Any], timeout: float, extra_headers: Any) -> dict[str, Any]:
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    headers = {
        "Content-Type": "application/json",
        "Authorization": "Bearer " + api_key,
    }
    if isinstance(extra_headers, str) and extra_headers.strip():
        try:
            extra_headers = json.loads(extra_headers)
        except json.JSONDecodeError:
            extra_headers = None
    if isinstance(extra_headers, dict):
        for key, value in extra_headers.items():
            if str(key).lower() in {"authorization", "content-type"}:
                continue
            headers[str(key)] = str(value)
    req = Request(url, data=body, headers=headers, method="POST")
    try:
        with urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8") or "{}")
    except HTTPError as exc:
        err_body = ""
        try:
            err_body = exc.read().decode("utf-8", errors="replace").strip().replace("\n", " ")[:240]
        except Exception:
            err_body = ""
        if err_body:
            raise RuntimeError("模型接口 HTTP %s：%s" % (exc.code, err_body)) from None
        raise RuntimeError("模型接口 HTTP %s" % exc.code) from None
    except URLError:
        raise RuntimeError("模型接口不可达") from None


def _message_content(raw: dict[str, Any]) -> str:
    choices = raw.get("choices") or []
    if not choices:
        raise RuntimeError("模型未返回内容")
    message = (choices[0] or {}).get("message") or {}
    content = message.get("content")
    if isinstance(content, list):
        parts = [str(part.get("text") or "") for part in content if isinstance(part, dict)]
        content = "".join(parts)
    text = str(content or "").strip()
    if not text:
        raise RuntimeError("模型返回空内容")
    return text


def _parse_json_object(text: str) -> dict[str, Any]:
    cleaned = text.strip()
    if cleaned.startswith("```"):
        cleaned = cleaned.strip("`")
        if cleaned.startswith("json"):
            cleaned = cleaned[4:]
        cleaned = cleaned.strip()
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start < 0 or end <= start:
        raise RuntimeError("模型未返回 JSON")
    data = json.loads(cleaned[start : end + 1])
    if not isinstance(data, dict):
        raise RuntimeError("模型 JSON 不是对象")
    return data


def embed_texts(spec: dict[str, Any], texts: list[str]) -> tuple[list[list[float]], dict[str, int]]:
    base = str(spec.get("baseUrl") or "").rstrip("/")
    model = str(spec.get("model") or "").strip()
    api_key = str(spec.get("apiKey") or "").strip()
    if not base or not model or not api_key:
        raise RuntimeError("模型配置不完整")
    timeout = request_timeout(spec, default_ms=60000, floor=15, cap=60)
    payload = {"model": model, "input": texts}
    raw = _post(base + "/embeddings", api_key, payload, timeout, spec.get("extraHeaders"))
    rows = raw.get("data") or []
    rows = sorted(rows, key=lambda item: int((item or {}).get("index") or 0))
    vectors: list[list[float]] = []
    for item in rows:
        embedding = (item or {}).get("embedding") or []
        vectors.append([float(value) for value in embedding])
    if len(vectors) != len(texts):
        raise RuntimeError("向量条数与评论不一致")
    return vectors, extract_usage(raw)
