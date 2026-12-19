// Personal gateway for Gemini Live-compatible providers. Never log requests or frames.
import {json, snapshot, manage, throttle, matches} from './runtime.mjs'
import {adminPage} from './admin.mjs'
const voices = env => [...new Set(env.VOICES.split(',').map(s => s.trim()).filter(Boolean))]
export function provider(env) {
  const url = new URL(env.UPSTREAM_URL)
  if (url.protocol !== 'wss:' || url.username || url.password || url.hash) throw Error('upstream')
  url.protocol = 'https:' // Worker fetch with Upgrade: websocket initiates a TLS WebSocket
  url.searchParams.set('key',env.UPSTREAM_KEY)
  return url
}

// Only the first input of a negotiated reconnect may seed completed text pairs.
function historyFrame(frame,deep) {
  const input=frame.clientContent, turns=input?.turns
  if(Object.keys(frame).length!==1 || input?.turnComplete!==false || Object.keys(input).length!==2 ||
     !Array.isArray(turns) || !turns.length || turns.length>16 || turns.length%2) throw Error('history')
  let remaining=4800
  const clean=turns.map(({role,parts,...extra},i)=>{
    const text=parts?.[0]?.text
    if(Object.keys(extra).length || role!==(i%2?'model':'user') || !Array.isArray(parts) || parts.length!==1 ||
       typeof text!=='string' || !text.trim() || Object.keys(parts[0]).length!==1 || (remaining-=text.length)<0) throw Error('turn')
    return {role,parts:[{text}]}
  })
  // Only HistoryConfig's initial-history phase needs a closing marker. It does not generate a reply.
  return {clientContent:{turns:clean,turnComplete:deep}}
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
    const profile=env.profile??'standard'
    if(!['standard','deep','companion'].includes(profile)) throw Error('profile')
    const model=profile==='deep'?'gemini-3.8-live-extended-thinking':
      profile==='companion'?'gemini-2.5-flash-native-audio-preview-12-2025':env.MODEL.replace(/^models\//,'')
    return {setup:{model:'models/'+model, generationConfig:{responseModalities:['AUDIO'],
      ...(profile==='deep'?{thinkingConfig:{thinkingLevel:'MEDIUM'}}:{}),
      ...(profile==='companion'?{enableAffectiveDialog:true}:{}),
      speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName}}}},
      ...(profile==='companion'?{proactivity:{proactiveAudio:true}}:{}),
      ...(profile==='deep' && env.history?{historyConfig:{initialHistoryInClientContent:true}}:{}),
      ...(locale ? {systemInstruction:{parts:[{text:`The user's preferred spoken and written language is ${locale}. Respond in this language unless the user asks otherwise. Keep proper nouns and intentional code-switching intact.`}]}} : {}),
      inputAudioTranscription:locale && profile!=='companion' && env.ASR_HINTS!=='off' ? {languageCodes:[locale]} : {}, outputAudioTranscription:{}}}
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

export function safeReply(raw,onReady) {
  const msg=JSON.parse(raw)
  if (msg.error) return JSON.stringify({error:{message:'Upstream rejected the request'}})
  if(msg.setupComplete || msg.setup_complete) onReady?.()
  return raw
}

// Public installations receive a short admission ticket, never a reusable Worker or provider secret.
const utf8 = new TextEncoder()
const ticketKey = env => crypto.subtle.importKey('raw',utf8.encode(env.APP_TOKEN),
  {name:'HMAC',hash:'SHA-256'},false,['sign','verify'])
const scope = (req,id) => utf8.encode(['orange-live-admission/v1',new URL(req.url).origin,
  req.headers.get('CF-Connecting-IP'),id].join('\n'))
async function ticket(req,env) {
  const id=`v1.${Math.floor(Date.now()/1000)+env.TICKET_TTL}.${crypto.randomUUID()}`
  const mac=await crypto.subtle.sign('HMAC',await ticketKey(env),scope(req,id))
  return `${id}.${btoa(String.fromCharCode(...new Uint8Array(mac)))}`
}
async function authorized(req,env,token) {
  const m=/^(v1\.(\d{10})\.[0-9a-f-]{36})\.([a-zA-Z0-9+/]{43}=)$/.exec(token)
  const now=Math.floor(Date.now()/1000)
  if(!m || +m[2]<=now || +m[2]>now+900) return false
  const mac=atob(m[3])
  return btoa(mac)===m[3] && crypto.subtle.verify('HMAC',await ticketKey(env),Uint8Array.from(mac,c=>c.charCodeAt(0)),scope(req,m[1]))
}
async function quota(req,env,route) {
  if(env.CONFIG_KV) return throttle(req,route,env.RATE_LIMIT_PER_MIN)
  // Backward compatibility only for deployments without runtime storage.
  const ip=req.headers.get('CF-Connecting-IP')
  if(!ip || !env.ACCESS_LIMIT) return json({error:'Quota unavailable'},503)
  try {
    const result=await env.ACCESS_LIMIT.limit({key:`${route}:${ip}`})
    return result.success ? null : json({error:'Try again later'},429)
  } catch {return json({error:'Quota unavailable'},503)}
}

// Begin the trusted setup as soon as the upstream socket opens, overlapping the phone's 101 response.
export function earlySetup(headers,env) {
  const voiceName=headers.get('X-Orange-Voice'), locale=headers.get('X-Orange-Language')
  if(!voiceName || !locale) return null
  try {
    return forward({setup:{generationConfig:{speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName}}}},
      inputAudioTranscription:{languageCodes:[locale]}}},env,false)
  } catch {return null}
}

// Only return constants: a provider's reason may contain credentials or user content.
function setupCategory(event) {
  const reason=typeof event.reason==='string'?event.reason.slice(0,256):''
  if(/enable[_ ]?affective[_ ]?dialog/i.test(reason)) return 'setup:affective'
  if(/proactivity|proactive[_ ]?audio/i.test(reason)) return 'setup:proactivity'
  if(/permission[_ ]denied|unauthenticated|forbidden|access denied/i.test(reason)) return 'setup:access'
  if(/resource[_ ]exhausted|quota|rate limit/i.test(reason) || event.code===1013) return 'setup:capacity'
  if(/model.{0,90}(?:not found|not supported|unknown|not available|does not exist)|unknown model/i.test(reason)) return 'setup:model'
  if(/invalid[_ ]argument|invalid json|unknown field/i.test(reason) || event.code===1007) return 'setup:parameters'
  if(event.code===1008) return 'setup:policy'
  if(event.code===1006 || event.type==='error') return 'setup:transport'
  return 'setup:unavailable'
}

export function bridge(client, upstream, timed=false) {
  let configured=false, closed=false, timer, ready=false, companion=false
  const close = (code=1000,reason='') => {
    if (closed) return
    closed=true
    if(timer) clearTimeout(timer)
    try { client.close(code,reason) } catch {}
    try { upstream.close(code) } catch {}
  }
  const upstreamEnded=event=>{
    if(event.code===1000) return close(1000)
    close(1011,companion && configured && !ready ? setupCategory(event) : '')
  }
  upstream.addEventListener('close',upstreamEnded)
  upstream.addEventListener('error',upstreamEnded)
  client.addEventListener('close',e=>close(e.code===1000 ? 1000 : 1011))
  client.addEventListener('error',()=>close(1011))
  return (env,initial=null) => {
    companion=env.profile==='companion'
    let firstInput=true
    const markReady=()=>{ready=true}
    client.addEventListener('message', ({data})=>{
      if (closed) return
      try {
        if (typeof data !== 'string') return close(1008)
        if (utf8.encode(data).length>65536) return close(1009)
        const msg=JSON.parse(data)
        const seed=env.history && configured && ready && firstInput && msg.clientContent
        const frame=seed?historyFrame(msg,env.profile==='deep'):forward(msg,env,configured)
        if(configured) firstInput=false
        upstream.send(JSON.stringify(frame)); configured=true
      } catch { close(1008) }
    })
    upstream.addEventListener('message',({data})=>{
      if (closed) return
      try { client.send(safeReply(typeof data==='string' ? data : new TextDecoder().decode(data),markReady)) }
      catch { close(1011) }
    })
    client.accept(); upstream.accept()
    if(initial) {configured=true;upstream.send(JSON.stringify(initial))}
    if(timed) timer=setTimeout(()=>close(1000),(env.SESSION_CAP_MIN??15)*60*1000)
  }
}

async function probe(env){
  const start=Date.now(),controller=new AbortController()
  let ws,timer
  const finish=(ok)=>({ok,setupComplete:ok,elapsedMs:Date.now()-start,...(ok?{}:{error:'上游未完成初始化'})})
  try {
    if(!env.UPSTREAM_KEY)return finish(false)
    const timeout=new Promise(resolve=>{timer=setTimeout(()=>{controller.abort();resolve(false)},8000)})
    const connect=(async()=>{
      const response=await fetch(provider(env),{headers:{Upgrade:'websocket'},redirect:'manual',signal:controller.signal})
      ws=response.webSocket
      if(!ws)return false
      if(controller.signal.aborted){ws.accept();ws.close(1000);return false}
      return new Promise(resolve=>{
        ws.addEventListener('error',()=>resolve(false))
        ws.addEventListener('close',()=>resolve(false))
        ws.addEventListener('message',({data})=>{
          try {
            const o=JSON.parse(typeof data==='string'?data:new TextDecoder().decode(data))
            if(o.error)resolve(false)
            else if(o.setupComplete || o.setup_complete)resolve(true)
          }catch{resolve(false)}
        })
        ws.accept()
        ws.send(JSON.stringify(earlySetup(new Headers({'X-Orange-Voice':voices(env)[0],'X-Orange-Language':'zh-CN'}),env)))
      })
    })()
    return finish(await Promise.race([connect,timeout]))
  }catch{return finish(false)}finally{clearTimeout(timer);try{ws?.close(1000)}catch{}}
}

export default {
  async fetch(req, bindings) {
    const path=new URL(req.url).pathname
    if(path==='/admin' && req.method==='GET') return adminPage()
    if(!['/session','/config','/live'].includes(path) && !path.startsWith('/admin/'))return json({error:'Not found'},404)
    let state
    try {state=await snapshot(bindings)} catch{return json({error:'Not configured'},503)}
    if(path.startsWith('/admin/'))return manage(req,state,probe)
    const {env}=state
    if (!env.APP_TOKEN || !env.UPSTREAM_KEY || !env.MODEL || !env.UPSTREAM_URL || !env.VOICES || !voices(env).length)
      return json({error:'Not configured'},503)
    const config={model:env.MODEL,voices:voices(env)}
    if(path==='/session') {
      if(req.method!=='POST') return json({error:'Method'},405)
      if(env.AUTO_ACCESS!=='on') return json({error:'Access disabled'},403)
      const denied=await quota(req,env,'issue')
      if(denied) return denied
      return json({...config,access:await ticket(req,env),expiresIn:env.TICKET_TTL})
    }
    const header=req.headers.get('Authorization') || ''
    const temporary=!header.startsWith('Bearer ') || !await matches(header.slice(7),env.APP_TOKEN)
    if(temporary) {
      if(env.AUTO_ACCESS!=='on' || path!=='/live' || !header.startsWith('Bearer ') || !await authorized(req,env,header.slice(7)))
        return json({error:'Unauthorized'},401)
      const denied=await quota(req,env,'live')
      if(denied) return denied
    }
    if (req.method!=='GET') return json({error:'Method'},405)
    if(path==='/config') return json(config)
    if(path!=='/live') return json({error:'Not found'},404)
    const profile=req.headers.get('X-Orange-Mode')??'standard'
    if(!['standard','deep','companion'].includes(profile))return json({error:'Unsupported mode'},400)
    env.profile=profile
    env.history=req.headers.get('X-Orange-History')==='1' && (profile!=='standard' || env.MODEL==='gemini-4-live')
    if(req.headers.get('Upgrade')?.toLowerCase()!=='websocket') return json({error:'WebSocket required'},426)
    try {
      const response=await fetch(provider(env),{headers:{Upgrade:'websocket'},redirect:'manual'})
      if(!response.webSocket) return json({error:'Provider unavailable'},502)
      const [phone,client]=Object.values(new WebSocketPair())
      const initial=earlySetup(req.headers,env)
      bridge(client,response.webSocket,temporary)(env,initial)
      const headers=initial?{'X-Orange-Setup':'1'}:{}
      if(profile!=='standard')headers['X-Orange-Mode']=profile
      if(env.history)headers['X-Orange-History']='1'
      return new Response(null,{status:101,webSocket:phone,headers})
    } catch {return json({error:'Connection failed'},502)}
  }
}
