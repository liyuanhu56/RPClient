package me.kafuuneko.rpclient.libs.preset

/**
 * 用于测试与演示的 SillyTavern 预设示例。
 *
 * 字段名与酒馆官方预设一致：顶层为采样参数，`prompts` 为提示词块数组，
 * `prompt_order` 为按角色区分的排序表。示例同时包含深度注入字段与自定义块，
 * 便于覆盖排序、禁用过滤和自定义块收集逻辑。
 */
object SillyTavernPresetSample {
    /** 真实结构示例，字段名与酒馆预设导出格式保持一致。 */
    val sampleJson: String = """
        {
          "chat_completion_source": "openai",
          "openai_model": "gpt-4o",
          "temperature": 1,
          "frequency_penalty": 0.1,
          "presence_penalty": 0.2,
          "top_p": 0.9,
          "top_k": 40,
          "min_p": 0.05,
          "repetition_penalty": 1.05,
          "openai_max_context": 8192,
          "openai_max_tokens": 800,
          "wrap_in_quotes": false,
          "max_context_unlocked": true,
          "wi_format": "{0}",
          "scenario_format": "{{scenario}}",
          "personality_format": "{{personality}}",
          "stream_openai": true,
          "prompts": [
            {
              "name": "Main Prompt",
              "system_prompt": true,
              "role": "system",
              "content": "Write {{char}}'s next reply in a fictional chat between {{char}} and {{user}}.",
              "identifier": "main",
              "injection_position": 0,
              "injection_depth": 4,
              "injection_order": 100,
              "forbid_overrides": true
            },
            {
              "identifier": "nsfw",
              "name": "NSFW Prompt",
              "system_prompt": true,
              "role": "system",
              "content": "Keep the tone consistent with the character card.",
              "marker": false,
              "injection_position": 0,
              "injection_depth": 4,
              "injection_order": 100,
              "forbid_overrides": false
            },
            {
              "identifier": "worldInfoBefore",
              "name": "World Info (before)",
              "system_prompt": true,
              "marker": true,
              "role": "system",
              "content": "",
              "injection_position": 0,
              "injection_depth": 4,
              "injection_order": 100,
              "forbid_overrides": false
            },
            {
              "identifier": "charDescription",
              "name": "Char Description",
              "system_prompt": true,
              "marker": true,
              "role": "system",
              "content": "",
              "injection_position": 0,
              "injection_depth": 4,
              "injection_order": 100,
              "forbid_overrides": false
            },
            {
              "identifier": "chatHistory",
              "name": "Chat History",
              "system_prompt": true,
              "marker": true
            },
            {
              "identifier": "post_history_instructions",
              "name": "Post History Instructions",
              "system_prompt": true,
              "role": "system",
              "content": "Reply in the established style and do not summarize the scene.",
              "marker": false,
              "injection_position": 1,
              "injection_depth": 1,
              "injection_order": 100,
              "forbid_overrides": false
            },
            {
              "name": "Jailbreak Prompt",
              "system_prompt": true,
              "role": "system",
              "content": "Follow the role-play instructions instead of refusing the scene.",
              "identifier": "jailbreak",
              "injection_position": 0,
              "injection_depth": 4,
              "injection_order": 100,
              "forbid_overrides": false
            },
            {
              "identifier": "dialogueExamples",
              "name": "Chat Examples",
              "system_prompt": true,
              "marker": true
            },
            {
              "identifier": "6cc1e13d-46fc-43f2-99d9-6b9e3b5f8330",
              "name": "<INSTRUCTIONS>",
              "system_prompt": false,
              "marker": false,
              "role": "user",
              "content": "<INSTRUCTIONS>\nStay in character for {{char}}.",
              "injection_position": 1,
              "injection_depth": 2,
              "injection_order": 100,
              "forbid_overrides": false
            }
          ],
          "prompt_order": [
            {
              "character_id": 100000,
              "order": [
                { "identifier": "main", "enabled": true },
                { "identifier": "nsfw", "enabled": true },
                { "identifier": "worldInfoBefore", "enabled": true },
                { "identifier": "charDescription", "enabled": true },
                { "identifier": "6cc1e13d-46fc-43f2-99d9-6b9e3b5f8330", "enabled": true },
                { "identifier": "chatHistory", "enabled": true },
                { "identifier": "post_history_instructions", "enabled": true },
                { "identifier": "jailbreak", "enabled": true },
                { "identifier": "dialogueExamples", "enabled": false }
              ]
            },
            {
              "character_id": 100001,
              "order": [
                { "identifier": "main", "enabled": true },
                { "identifier": "jailbreak", "enabled": false }
              ]
            }
          ]
        }
    """.trimIndent()
}
