// Personal gateway for Gemini Live-compatible providers. Never log requests or frames.
const json = (body, status = 200) => Response.json(body, {status, headers:{'Cache-Control':'no-store'}})
const voices = env => [...new Set(env.VOICES.split(',').map(s => s.trim()).filter(Boolean))]
export function provider(env) {
  const url = new URL(env.UPSTREAM_URL)
  if (url.protocol !== 'wss:' || url.username || url.password || url.hash) throw Error('upstream')
  url.protocol = 'https:' // Worker fetch with Upgrade: websocket initiates a TLS WebSocket
  url.searchParams.set('key',env.UPSTREAM_KEY)
  return url
}

export function forward(msg, env, configured) {
  if (Object.keys(msg).length !== 1) throw Error('one operation per frame')
  if (!configured) {
    const voiceName = msg.setup?.generationConfig?.speechConfig?.voiceConfig?.prebuiltVoiceConfig?.voiceName
    if (!voices(env).includes(voiceName)) throw Error('voice')
    const hints=msg.setup?.inputAudioTranscription?.languageCodes
    const locales=['zh-CN','zh-TW','en-US','ja-JP','ko-KR','es-ES','fr-FR','de-DE','pt-BR','it-IT','ru-RU']
    if(hints!==undefined && (!Array.isArray(hints)||hints.length!==1||!locales.includes(hints[0]))) throw Error('language')
    const locale=hints?.[0]
    return {setup:{model:env.MODEL.startsWith('models/')?env.MODEL:'models/'+env.MODEL, generationConfig:{responseModalities:['AUDIO'],
      speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName}}}},
      ...(locale ? {systemInstruction:{parts:[{text:`The user's preferred spoken and written language is ${locale}. Respond in this language unless the user asks otherwise. Keep proper nouns and intentional code-switching intact.`}]}} : {}),
      inputAudioTranscription:locale && env.ASR_HINTS!=='off' ? {languageCodes:[locale]} : {}, outputAudioTranscription:{}}}
  }
  const input=msg.realtimeInput
  if (!input || Object.keys(input).length !== 1) throw Error('input')
  if (input.audioStreamEnd === true) return {realtimeInput:{audioStreamEnd:true}}
  if (typeof input.text === 'string' && input.text.trim() && input.text.length <= 8000)
    return {realtimeInput:{text:input.text}}
  const a=input.audio
  if (a?.mimeType === 'audio/pcm;rate=16000' && typeof a.data === 'string' && a.data.length <= 48000 && /^[A-Za-z0-9+/]+={0,2}$/.test(a.data))
    return {realtimeInput:{audio:{mimeType:a.mimeType,data:a.data}}}
  throw Error('unsupported input')
}

export function safeReply(raw) {
  const msg=JSON.parse(raw)
  if (msg.error) return JSON.stringify({error:{message:'Upstream rejected the request'}})
  return raw
}

export function bridge(client, upstream) {
  let configured=false, closed=false
  const close = (code=1000) => {
    if (closed) return
    closed=true
    for (const s of [client, upstream]) { try { s.close(code) } catch {} }
  }
  for (const s of [client, upstream]) {
    s.addEventListener('close', e=>close(e.code===1000 ? 1000 : 1011))
    s.addEventListener('error', ()=>close(1011))
  }
  return env => {
    client.addEventListener('message', ({data})=>{
      if (closed) return
      try {
        if (typeof data !== 'string' || data.length>65536) return close(1009)
        const frame=forward(JSON.parse(data),env,configured)
        upstream.send(JSON.stringify(frame)); configured=true
      } catch { close(1008) }
    })
    upstream.addEventListener('message',({data})=>{
      if (closed) return
      try { client.send(safeReply(typeof data==='string' ? data : new TextDecoder().decode(data))) }
      catch { close(1011) }
    })
    client.accept(); upstream.accept()
  }
}

export default {
  async fetch(req, env) {
    if (!env.APP_TOKEN || !env.UPSTREAM_KEY || !env.MODEL || !env.UPSTREAM_URL || !env.VOICES || !voices(env).length)
      return json({error:'Not configured'},503)
    if (req.headers.get('Authorization') !== 'Bearer '+env.APP_TOKEN) return json({error:'Unauthorized'},401)
    if (req.method!=='GET') return json({error:'Method'},405)
    const path=new URL(req.url).pathname
    if(path==='/config') return json({model:env.MODEL,voices:voices(env)})
    if(path!=='/live') return json({error:'Not found'},404)
    if(req.headers.get('Upgrade')?.toLowerCase()!=='websocket') return json({error:'WebSocket required'},426)
    try {
      const response=await fetch(provider(env),{headers:{Upgrade:'websocket'},redirect:'manual'})
      if(!response.webSocket) return json({error:'Provider unavailable'},502)
      const [phone,client]=Object.values(new WebSocketPair())
      bridge(client,response.webSocket)(env)
      return new Response(null,{status:101,webSocket:phone})
    } catch {return json({error:'Connection failed'},502)}
  }
}
