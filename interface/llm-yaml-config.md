# LLM 配置说明

## 模型分工

后端在 `src/main/resources/application.yml` 中维护两套独立配置：

| 功能 | 配置前缀 | 模型 |
| --- | --- | --- |
| 图片物体识别、气泡定位 | `grounding-*` | `gemini-3.5-flash-lite` |
| 单词卡释义、例句和多语言补全 | `enrichment-*` | `gpt-6-luna` |

```yaml
lingolens:
  llm:
    enabled: ${LINGOLENS_LLM_ENABLED:false}
    grounding-invoke-url: ${LINGOLENS_LLM_GROUNDING_INVOKE_URL:https://generativelanguage.googleapis.com/v1beta}
    grounding-api-key: ${LINGOLENS_LLM_GROUNDING_API_KEY:}
    grounding-provider: ${LINGOLENS_LLM_GROUNDING_PROVIDER:gemini}
    grounding-model: ${LINGOLENS_LLM_GROUNDING_MODEL:gemini-3.5-flash-lite}
    grounding-fallback-model: ${LINGOLENS_LLM_GROUNDING_FALLBACK_MODEL:gemini-flash-lite-latest}
    enrichment-invoke-url: ${LINGOLENS_LLM_ENRICHMENT_INVOKE_URL:https://api.openai.com/v1/chat/completions}
    enrichment-authorization: ${LINGOLENS_LLM_ENRICHMENT_AUTHORIZATION:}
    enrichment-model: ${LINGOLENS_LLM_ENRICHMENT_MODEL:gpt-6-luna}
```

物体识别使用 Gemini 原生 `generateContent` 请求。后端会下载图片、压缩到长边 768px，
通过 `inline_data` 发送，并把 Gemini 返回的 0-1000 `box_2d` 转成前端使用的百分比坐标。
首选模型请求失败时，会自动回退到 `gemini-flash-lite-latest`。

## 本地启动

```powershell
$env:LINGOLENS_LLM_ENABLED="true"
$env:LINGOLENS_LLM_GROUNDING_INVOKE_URL="https://generativelanguage.googleapis.com/v1beta"
$env:LINGOLENS_LLM_GROUNDING_API_KEY="<gemini-api-key>"
$env:LINGOLENS_LLM_ENRICHMENT_INVOKE_URL="https://api.openai.com/v1/chat/completions"
$env:LINGOLENS_LLM_ENRICHMENT_AUTHORIZATION="Bearer <openai-api-key>"
```

不要把真实 key 提交到仓库。`authorization` 既支持完整的 `Bearer ...`，也支持只填写 key，
后端会自动补上 `Bearer`。

## Jenkins 与 Docker

Jenkins 构建页面需要填写：

- `LLM_GROUNDING_INVOKE_URL`：Gemini Developer API 基础地址，通常无需修改。
- `LLM_ENRICHMENT_INVOKE_URL`：默认是 OpenAI Chat Completions 地址。

Jenkins Credentials 需要存在两个 Secret text：

- `lingolens-gemini-api-key`：Google Gemini API key。
- `lingolens-openai-llm-authorization`：OpenAI API key。

`Jenkinsfile` 会把这些值分别注入 Docker，不再让两个供应商共用同一个地址或密钥。

## 去重规则

物体识别的批量和流式结果都会优先按标准化后的 `labels.en` 去重。即使模型返回
`chair-1`、`chair-2` 等不同 `id`，同一帧中也只保留第一个 `chair` 气泡。
