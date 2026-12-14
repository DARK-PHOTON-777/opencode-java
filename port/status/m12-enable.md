# m12: ai tests enabled on the harness

| test file | enabled | disabled |
|---|---|---|
| provider/OpenAIChatTest | 83 | 7 (need providers openai, azure, xai) |
| ExecutorTest | 41 | 6 (openai provider, header redaction context, socket close event) |
| ToolRuntimeTest | 20 | 7 (Schema JSON generator, AnthropicMessages, one divergence below) |
| LoopTest | 15 | 4 (promise-api, Schema JSON generator) |

Open divergence: `ToolRuntime.settle()` drops extra fields from a tool's `{type, value}` result;
upstream tool-runtime.ts:92-93 passes the encoded object through.
