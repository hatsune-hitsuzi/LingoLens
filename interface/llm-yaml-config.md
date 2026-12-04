# LLM 配置说明

## 模型分工

后端在 `src/main/resources/application.yml` 中维护两套独立配置：

| 功能 | 配置前缀 | 模型 |
| --- | --- | --- |
| 图片物体识别、气泡定位 | `grounding-*` | `nvidia/cosmos3-nano-reasoner` |
| 单词卡释义、例句和多语言补全 | `enrichment-*` | `gpt-6-luna` |

```yaml
lingolens:
  llm:
    enabled: ${LINGOLENS_LLM_ENABLED:false}
    grounding-invoke-url: ${LINGOLENS_LLM_GROUNDING_INVOKE_URL:}
    grounding-authorization: ${LINGOLENS_LLM_GROUNDING_AUTHORIZATION:}
    grounding-model: ${LINGOLENS_LLM_GROUNDING_MODEL:nvidia/cosmos3-nano-reasoner}
    enrichment-invoke-url: ${LINGOLENS_LLM_ENRICHMENT_INVOKE_URL:https://api.openai.com/v1/chat/completions}
    enrichment-authorization: ${LINGOLENS_LLM_ENRICHMENT_AUTHORIZATION:}
    enrichment-model: ${LINGOLENS_LLM_ENRICHMENT_MODEL:gpt-6-luna}
```

`Cosmos3 Nano Reasoner` 的 `grounding-invoke-url` 必须填写实际可访问的 OpenAI-compatible
`/v1/chat/completions` 地址。该地址不会回退到 OpenAI，避免把 NVIDIA 模型名误发给 OpenAI。
自托管服务不需要鉴权时，可以不设置 `grounding-authorization`。

## 本地启动

```powershell
$env:LINGOLENS_LLM_ENABLED="true"
$env:LINGOLENS_LLM_GROUNDING_INVOKE_URL="https://your-cosmos-host/v1/chat/completions"
$env:LINGOLENS_LLM_GROUNDING_AUTHORIZATION="Bearer <nvidia-or-provider-key>"
$env:LINGOLENS_LLM_ENRICHMENT_INVOKE_URL="https://api.openai.com/v1/chat/completions"
$env:LINGOLENS_LLM_ENRICHMENT_AUTHORIZATION="Bearer <openai-api-key>"
```

不要把真实 key 提交到仓库。`authorization` 既支持完整的 `Bearer ...`，也支持只填写 key，
后端会自动补上 `Bearer`。

## Jenkins 与 Docker

Jenkins 构建页面需要填写：

- `LLM_GROUNDING_INVOKE_URL`：Cosmos3 Nano Reasoner 服务地址。
- `LLM_ENRICHMENT_INVOKE_URL`：默认是 OpenAI Chat Completions 地址。

Jenkins Credentials 需要存在两个 Secret text：

- `lingolens-llm-authorization`：NVIDIA/Cosmos 服务密钥，保留了原有凭据 ID。
- `lingolens-openai-llm-authorization`：OpenAI API key。

`Jenkinsfile` 会把这些值分别注入 Docker，不再让两个供应商共用同一个地址或密钥。

## 去重规则

物体识别的批量和流式结果都会优先按标准化后的 `labels.en` 去重。即使模型返回
`chair-1`、`chair-2` 等不同 `id`，同一帧中也只保留第一个 `chair` 气泡。
