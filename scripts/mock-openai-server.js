const http = require('http');

const port = Number(process.env.PORT || 18765);
const delayMs = Number(process.env.DELAY_MS || 450);
const emptyResponse = process.env.EMPTY_RESPONSE === '1';
const fixedAnswer = [
  '结论：主要局限是实时转写依赖系统服务，仍需保持应用在前台。',
  '依据：课题资料写明尚未取得小V帮记的公开实时转写接口。',
  '补充：下一步会扩大真实答辩场景测试样本，并评估低延迟语音服务的说话人分离能力。'
].join('\n');

function answerFor(payload) {
  const messages = Array.isArray(payload.messages) ? payload.messages : [];
  const user = [...messages].reverse().find(message => message.role === 'user');
  if (!user || typeof user.content !== 'string') return fixedAnswer;
  const marker = '当前考官问题（请只回答这一题）：';
  const markerIndex = user.content.lastIndexOf(marker);
  const question = markerIndex >= 0
    ? user.content.slice(markerIndex + marker.length).trim().split('\n')[0]
    : '未识别问题';
  return [
    `结论：正在回答“${question}”。`,
    '依据：课题资料写明尚未取得小V帮记的公开实时转写接口。',
    '补充：系统会丢弃问题变化前的旧流，只保留当前问题的回答。'
  ].join('\n');
}

const server = http.createServer((request, response) => {
  if (request.method !== 'POST' || !request.url.endsWith('/chat/completions')) {
    response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    response.end('Not found');
    return;
  }

  let body = '';
  request.on('data', chunk => { body += chunk; });
  request.on('end', () => {
    let payload;
    try {
      payload = JSON.parse(body || '{}');
    } catch (error) {
      response.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
      response.end(JSON.stringify({ error: { message: 'Invalid JSON' } }));
      return;
    }

    const prompt = JSON.stringify(payload);
    if (!prompt.includes('当前考官问题')) {
      response.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
      response.end(JSON.stringify({ error: { message: 'Missing current question' } }));
      return;
    }

    const answer = emptyResponse ? '' : answerFor(payload);
    if (payload.stream !== true) {
      response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      response.end(JSON.stringify({
        choices: [{ message: { content: answer } }]
      }));
      return;
    }

    response.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache',
      Connection: 'keep-alive'
    });
    const pieces = answer.match(/.{1,18}/gs);
    if (!pieces) {
      response.end('data: [DONE]\n\n');
      return;
    }
    let index = 0;
    const timer = setInterval(() => {
      if (index < pieces.length) {
        response.write(`data: ${JSON.stringify({
          choices: [{ delta: { content: pieces[index++] } }]
        })}\n\n`);
      } else {
        clearInterval(timer);
        response.end('data: [DONE]\n\n');
      }
    }, delayMs);
  });
});

server.listen(port, '0.0.0.0', () => {
  console.log(`Mock OpenAI server listening on ${port}`);
});
