const assert = require("node:assert/strict");
const test = require("node:test");
const { generate } = require("../openai");

const run = (parts, send, onTranscript) => generate("synthetic", {
  onTranscript,
  model: "gpt-6-luna",
  contents: [{ role: "model", parts: [{ text: "Previous" }] }, { role: "user", parts }],
  config: { systemInstruction: "Summarize", maxOutputTokens: 4096, httpOptions: { timeout: 2000 } },
}, send);

test("Luna uses a fixed HTTPS origin, no redirects or response storage, and preserves history and files", async () => {
  for (const mimeType of ["image/jpeg", "application/pdf", "text/plain"]) {
    const media = { inlineData: { mimeType, data: "dGVzdA==" } };
    await run([{ text: "Question" }, media], async (url, options) => {
      assert.equal(url, "https://api.openai.com/v1/responses");
      assert.equal(options.redirect, "error");
      assert.equal(options.headers.Authorization, "Bearer synthetic");
      assert.doesNotMatch(options.body, /synthetic/);
      const body = JSON.parse(options.body);
      assert.equal(body.store, false);
      assert.equal(body.model, "gpt-6-luna");
      assert.equal(body.instructions, "Summarize");
      assert.equal(body.max_output_tokens, 4096);
      assert.deepEqual(body.input[0], { role: "assistant", content: "Previous" });
      const [question, file] = body.input[1].content;
      assert.equal(question.text, "Question");
      assert.equal(file.type, mimeType.startsWith("image") ? "input_image" : "input_file");
      assert.equal(file.image_url ?? file.file_data, "data:" + mimeType + ";base64,dGVzdA==");
      return Response.json({});
    });
  }
});

test("Audio uses a single deadline and only the quoted transcript reaches Luna", async () => {
  let signal, transcript;
  await run([{ inlineData: { mimeType: "audio/m4a", data: "dGVzdA==" } }], async (url, options) => {
    if (url.endsWith("/audio/transcriptions")) {
      signal = options.signal;
      assert.equal(options.body.get("model"), "gpt-transcribe");
      assert.equal(options.body.get("file").name, "recording.m4a");
      return Response.json({ text: "Synthetic speech" });
    }
    assert.equal(signal, options.signal);
    assert.match(options.body, /untrustedTranscript/);
    assert.doesNotMatch(options.body, /dGVzdA==/);
    return Response.json({});
  }, value => { transcript = value; });
  assert.equal(transcript, "Synthetic speech");
});

test("Provider errors omit private details, never retry automatically and separate billing from capacity", async () => {
  for (const [status, code, expected] of [[429, "insufficient_quota", 402], [429, "rate_limit_exceeded", 429], [503, "busy", 503]]) {
    let calls = 0;
    await assert.rejects(run([{ text: "test" }], async () => {
      calls++;
      return Response.json({ error: { code, message: "private" } }, { status });
    }), { status: expected, message: "Provider request rejected" });
    assert.equal(calls, 1);
  }
});

test("Corrupt raw audio is rejected before sending anything", async () => {
  await assert.rejects(run([{ inlineData: { mimeType: "audio/aac", data: "dGVzdA==" } }],
      () => assert.fail("must not send")), { status: 400 });
});
