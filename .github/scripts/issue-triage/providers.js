// The AI providers shared by the issue triage, the issue fix and the pull request fix scripts:
// the 100milionseek endpoint first, the free OpenRouter models as the fallback.
//
// A provider is used only when its key is set. The repository variables replace the model lists,
// with several models separated by commas.
const PRIMARY = {
  name: '100milionseek',
  url: 'https://100milionseek.top/v1/chat/completions',
  keyEnv: 'HMS_API_KEY',
  modelEnv: 'ISSUE_TRIAGE_MODEL',
  defaultModels: ['deepseek-v4.1-flash-free'],
  // Thinking shares max_tokens with the reply, and on a long prompt it can use all of them,
  // which leaves content null and finish_reason "length" behind. These tasks need the JSON
  // reply, not the reasoning.
  reasoningEffort: 'none',
};

const FALLBACK = {
  name: 'openrouter',
  url: 'https://openrouter.ai/api/v1/chat/completions',
  keyEnv: 'OPENROUTER_API_KEY',
  modelEnv: 'ISSUE_TRIAGE_OPENROUTER_MODEL',
  defaultModels: [
    'nvidia/nemotron-3.5-super-vl:free',
    'google/gemma-4-26b-a4b-it:free',
    'google/gemma-4-31b-it:free',
  ],
};

const DEFAULT_TIMEOUT_MS = 90 * 1000;
const DEFAULT_RETRY_DELAY_MS = 20 * 1000;

// What a proxy that does not forward reasoning_effort answers 400 with: the name of the
// parameter, or that it is an unknown field.
const REJECTED_PARAMETER = /reasoning_effort|unknown|unsupported|unrecognized|unexpected|not permitted/i;

function parseModels(value, defaults) {
  const models = (value || '').split(',').map((model) => model.trim()).filter(Boolean);
  return models.length > 0 ? models : defaults;
}

/**
 * The providers that have a key, in the order they are asked.
 */
function buildProviders(env = process.env) {
  const providers = [];
  for (const provider of [PRIMARY, FALLBACK]) {
    const key = (env[provider.keyEnv] || '').trim();
    if (!key) continue;
    providers.push({
      ...provider,
      key,
      models: parseModels(env[provider.modelEnv], provider.defaultModels),
    });
  }
  return providers;
}

/**
 * Reads the JSON object from a reply. Throws if there is none, so the next model is tried.
 * Some models wrap the JSON in a code block or add text around it.
 */
function extractJson(content) {
  if (typeof content !== 'string') throw new Error('The reply has no text');

  const start = content.indexOf('{');
  const end = content.lastIndexOf('}');
  if (start === -1 || end < start) throw new Error('The reply has no JSON object');

  return JSON.parse(content.slice(start, end + 1));
}

async function postChat({ url, model, messages, apiKey, reasoningEffort, fetchImpl, maxTokens, timeoutMs }) {
  const response = await fetchImpl(url, {
    method: 'POST',
    headers: { Authorization: `Bearer ${apiKey}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({
      model,
      messages,
      temperature: 0,
      max_tokens: maxTokens,
      ...(reasoningEffort ? { reasoning_effort: reasoningEffort } : {}),
      stream: false,
    }),
    signal: AbortSignal.timeout(timeoutMs),
  });
  return { response, text: await response.text() };
}

async function requestChat({
  url,
  model,
  messages,
  apiKey,
  reasoningEffort,
  fetchImpl = fetch,
  maxTokens = 2000,
  timeoutMs = DEFAULT_TIMEOUT_MS,
}) {
  let { response, text } = await postChat({
    url,
    model,
    messages,
    apiKey,
    reasoningEffort,
    fetchImpl,
    maxTokens,
    timeoutMs,
  });

  // Not every proxy forwards the parameter, and the ones that do not refuse the whole request.
  // A 400 that names it means it alone was the problem, so one more try without it keeps
  // triage and the fixes on the primary endpoint.
  if (!response.ok && response.status === 400 && reasoningEffort && REJECTED_PARAMETER.test(text)) {
    ({ response, text } = await postChat({
      url,
      model,
      messages,
      apiKey,
      fetchImpl,
      maxTokens,
      timeoutMs,
    }));
  }

  if (!response.ok) {
    const error = new Error(`HTTP ${response.status}: ${text.slice(0, 500)}`);
    error.status = response.status;
    throw error;
  }

  const data = JSON.parse(text);
  // An OpenAI-compatible provider can report an error with a 200 status.
  if (data.error) throw new Error(`Provider error: ${JSON.stringify(data.error).slice(0, 500)}`);

  const content = data.choices?.[0]?.message?.content;
  if (typeof content !== 'string') {
    const finish = data.choices?.[0]?.finish_reason;
    throw new Error(`The reply has no text${finish ? ` (finish reason: ${finish})` : ''}`);
  }
  return content;
}

/**
 * Asks each provider in order. Within one provider the first model is tried twice, as a free
 * endpoint can fail for a short time; an auth or quota failure moves on to the next provider.
 * parse turns the reply into a value and throws when it is not usable, which tries the next
 * model as well.
 *
 * With a tool handler, a reply may be a tool request instead of the final value. The tool result
 * is appended to the conversation and the same model is asked again, up to maxToolCalls. A tool
 * conversation is not replayed on a second attempt of the same model: it can be long, and the
 * next model is a better use of the request.
 */
async function askProviders({
  providers,
  messages,
  core,
  fetchImpl = fetch,
  retryDelayMs = DEFAULT_RETRY_DELAY_MS,
  maxTokens,
  timeoutMs,
  parse,
  tool,
  maxToolCalls = 0,
}) {
  const failures = [];

  for (const provider of providers) {
    // One attempt per model when tools are used, the first model twice otherwise.
    const attempts = tool ? provider.models : [provider.models[0], ...provider.models];

    for (let i = 0; i < attempts.length; i++) {
      const model = attempts[i];
      if (!tool && i === 1 && retryDelayMs > 0) {
        await new Promise((resolve) => setTimeout(resolve, retryDelayMs));
      }

      try {
        let conversation = messages;

        for (let calls = 0; ; calls++) {
          const content = await requestChat({
            url: provider.url,
            model,
            messages: conversation,
            apiKey: provider.key,
            // The setting belongs to the model, so a replacement picked through the model
            // variable does not get a parameter it may not know.
            reasoningEffort: /deepseek/i.test(model) ? provider.reasoningEffort : undefined,
            fetchImpl,
            maxTokens,
            timeoutMs,
          });

          if (tool) {
            let request = null;
            try {
              request = extractJson(content);
            } catch {
              // Not JSON: parse below reports it and the next model is tried.
            }

            if (request && typeof request.tool === 'string' && !request.type) {
              if (calls >= maxToolCalls) {
                throw new Error(`The reply asked for more than ${maxToolCalls} tools`);
              }
              const result = await tool(request);
              core.info(
                `Tool ${request.tool}: ${JSON.stringify(result).slice(0, 300)}`
              );
              conversation = [
                ...conversation,
                { role: 'assistant', content },
                { role: 'user', content: JSON.stringify({ tool_result: result }) },
              ];
              continue;
            }
          }

          return { value: parse(content), model: `${provider.name}/${model}` };
        }
      } catch (error) {
        core.warning(`${provider.name}/${model} failed: ${error.message}`);
        failures.push(`${provider.name}/${model}: ${error.message}`);
        // A bad key, no quota or too many requests fails for every model here.
        if ([401, 402, 403, 429].includes(error.status)) break;
      }
    }
  }

  throw new Error(`No provider returned a usable reply.\n${failures.join('\n')}`);
}

module.exports = {
  PRIMARY,
  FALLBACK,
  askProviders,
  buildProviders,
  extractJson,
  parseModels,
  requestChat,
};
