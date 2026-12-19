// A request sees a fixed snapshot. No per-frame KV access and no isolate config cache.
const defaults=Object.freeze({UPSTREAM_URL:'wss://api.wnykrlly.cn/v1beta/live',MODEL:'gemini-4-live',VOICES:'Kore,Puck,Aoede,Charon,Fenrir,Zephyr',AUTO_ACCESS:'off',ASR_HINTS:'on',TICKET_TTL:300,SESSION_CAP_MIN:15,RATE_LIMIT_PER_MIN:8})
const bounds={TICKET_TTL:[60,900],SESSION_CAP_MIN:[1,120],RATE_LIMIT_PER_MIN:[1,120]}
const secretNames=['APP_TOKEN','UPSTREAM_KEY']
const configKey='orange:config:v1'
const secretKey=name=>'orange:secret:'+name
const json=(data,status=200,extra={})=>Response.json(data,{status,headers:{'Cache-Control':'no-store','X-Content-Type-Options':'nosniff',...extra}})
export {json}
const utf8=new TextEncoder()
const hmac=key=>crypto.subtle.importKey('raw',utf8.encode(key),{name:'HMAC',hash:'SHA-256'},false,['sign','verify'])
const sign=async(key,data)=>new Uint8Array(await crypto.subtle.sign('HMAC',key,utf8.encode(data)))
// Verify a proof over a fixed domain using Web Crypto instead of comparing the supplied text.
export async function matches(value,reference){
  if(!reference || typeof value!=='string' || !value || value.length>4096) return false
  const key=await hmac(reference), proof=await sign(key,'orange-live:compare:v1')
  return crypto.subtle.verify('HMAC',await hmac(value),proof,utf8.encode('orange-live:compare:v1'))
}
const encode=bytes=>btoa(String.fromCharCode(...bytes)).replaceAll('+','-').replaceAll('/','_').replaceAll('=','')
const sessionKey=async token=>crypto.subtle.importKey('raw',await sign(await hmac(token),'orange-live:admin-cookie:v1'),{name:'HMAC',hash:'SHA-256'},false,['sign','verify'])
const cookieName='__Host-orange-admin'
const cookie=(token='',age=0)=>`${cookieName}=${token}; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=${age}`
const clear={'Set-Cookie':cookie()}
async function mint(env,origin){
  const id=`${Math.floor(Date.now()/1000)+7200}.${crypto.randomUUID()}`
  return cookie(id+'.'+encode(await sign(await sessionKey(env.APP_TOKEN),origin+'\n'+id)),7200)
}
async function signed(req,env,origin){
  const raw=(req.headers.get('Cookie')||'').split(';').map(v=>v.trim()).find(v=>v.startsWith(cookieName+'='))?.slice(cookieName.length+1)
  const m=/^((\d{10})\.[0-9a-f-]{36})\.([A-Za-z0-9_-]{43})$/.exec(raw||'')
  const now=Math.floor(Date.now()/1000)
  if(!env.APP_TOKEN||!m||+m[2]<=now||+m[2]>now+7200) return false
  const sig=Uint8Array.from(atob(m[3].replaceAll('-','+').replaceAll('_','/')+'='),c=>c.charCodeAt(0))
  return encode(sig)===m[3] && crypto.subtle.verify('HMAC',await sessionKey(env.APP_TOKEN),sig,utf8.encode(origin+'\n'+m[1]))
}
class Invalid extends Error {}
function validate(name,value){
  const fail=msg=>{throw new Invalid(`${name}：${msg}`)}
  if(!Object.hasOwn(defaults,name)) throw new Invalid('包含不支持的字段')
  if(Object.hasOwn(bounds,name)){
    const [lo,hi]=bounds[name]
    if(typeof value==='string' && /^\d+$/.test(value))value=Number(value)
    if(!Number.isInteger(value)||value<lo||value>hi) fail(`请输入 ${lo}–${hi} 的整数`)
    return value
  }
  if(typeof value!=='string'||value.length>2048) fail('格式不正确')
  value=value.trim()
  if(name==='UPSTREAM_URL'){
    let url
    try{url=new URL(value)}catch{fail('请输入有效地址')}
    if(!/^wss:\/\//i.test(value)||url.protocol!=='wss:'||!url.hostname||url.username||url.password||/[#?\\\s]/.test(value)||value.split('/')[2].includes('@')) fail('请使用不带凭据、查询或片段的 wss:// 地址')
    return url.href
  }
  if(name==='MODEL'){
    if(!/^[A-Za-z0-9._-]+$/.test(value)) fail('只能包含英文字母、数字、点、短横线和下划线')
  } else if(name==='VOICES'){
    const items=value.split(',').map(v=>v.trim());if(items.some(v=>!(/^[A-Za-z]+$/).test(v))) fail('用逗号分隔非空的英文音色名')
    return [...new Set(items)].join(',')
  } else if(!['on','off'].includes(value)) fail('只能是 on 或 off')
  return value
}
const obj=v=>v && typeof v==='object' && !Array.isArray(v)
async function record(kv,key){const raw=await kv.get(key);return raw===null?null:JSON.parse(raw)}
export async function snapshot(bindings){
  const kv=bindings.CONFIG_KV
  let overrides={},records=[],unavailable=false,version='env'
  if(kv){
    try {
      const [saved,...secrets]=await Promise.all([record(kv,configKey),...secretNames.map(n=>record(kv,secretKey(n)))])
      if(saved){
        if(!obj(saved.values))throw Error('invalid')
        const valid=Object.fromEntries(Object.entries(saved.values).map(([n,v])=>[n,validate(n,v)]))
        overrides=valid;version=saved.version
      }
      records=secrets
    }catch{unavailable=true}
  }
  const sources={},config={},secrets={}
  const env={CONFIG_KV:kv,ACCESS_LIMIT:bindings.ACCESS_LIMIT}
  for(const [name,fallback] of Object.entries(defaults)){
    const value=overrides[name]??bindings[name]??fallback
    sources[name]=Object.hasOwn(overrides,name)?'kv':bindings[name]!=null?'env':'default'
    // Allow an existing prefixed model in legacy environment bindings only.
    config[name]=validate(name,name==='MODEL' && typeof value==='string'?value.replace(/^models\//,''):value)
  }
  Object.assign(env,config)
  secretNames.forEach((n,i)=>{
    const r=records[i]
    env[n]=r?.value||bindings[n]
    if(n==='UPSTREAM_KEY') {
      // An address edit is not consent to send the previous host's credential elsewhere.
      const owner=r?.value?r.host:new URL(bindings.UPSTREAM_URL??defaults.UPSTREAM_URL).host
      if(owner!==new URL(config.UPSTREAM_URL).host) env[n]=undefined
    }
    secrets[n]={set:Boolean(env[n]),modifiedAt:env[n]?r?.modifiedAt??null:null}
  })
  return {env,overrides,unavailable,publicView:{config,sources,secrets,version,storage:!kv?'unbound':unavailable?'fallback':'kv'}}
}
// Bounded sliding windows per isolate. Keep timestamps across runtime limit changes.
const windows=new Map()
let sweep=0
export function throttle(req,scope,limit){
  const address=req.headers.get('CF-Connecting-IP')
  if(!address || address.length>64) return json({error:'无法确认来源地址'},503)
  const now=Date.now(),cut=now-60000
  if(now>=sweep || windows.size>=20000){
    for(const [k,v] of windows)if(v.at(-1)<=cut)windows.delete(k)
    sweep=now+30000
  }
  const key=new URL(req.url).origin+'|'+scope+'|'+address
  if(!windows.has(key)&&windows.size>=20000) return json({error:'服务繁忙'},503)
  const hits=(windows.get(key)||[]).filter(t=>t>cut)
  if(hits.length>=limit)return json({error:'操作太频繁，请稍后再试'},429,{'Retry-After':String(Math.max(1,Math.ceil((hits[0]+60000-now)/1000)))})
  hits.push(now);windows.set(key,hits);return null
}
async function input(req){
  if(!/^application\/json(?:;|$)/i.test(req.headers.get('content-type')||'') || Number(req.headers.get('Content-Length'))>16384) throw new Invalid('需要小于 16 KB 的 JSON 对象')
  const reader=req.body?.getReader();if(!reader)return {}
  const decoder=new TextDecoder();let body='',size=0
  for(;;){const {done,value}=await reader.read();if(done)break;size+=value.length;if(size>16384){await reader.cancel();throw new Invalid('请求过长')};body+=decoder.decode(value,{stream:true})}
  try{const data=JSON.parse(body+decoder.decode());if(obj(data))return data}catch{}
  throw new Invalid('请求格式错误')
}
const denied=()=>json({error:'请重新登录'},401)
export async function manage(req,state,probe){
  const {env,publicView,unavailable,overrides}=state
  const {origin,pathname:path,search}=new URL(req.url)
  const login=path==='/admin/login'&&req.method==='POST'
  if(search||(!login && !await signed(req,env,origin)))return denied()
  if((req.headers.has('Origin') && req.headers.get('Origin')!==origin)||req.headers.get('Sec-Fetch-Site')==='cross-site')return json({error:'请从管理页操作'},403)
  if(login){const refused=throttle(req,'admin-login',5);if(refused)return refused}
  if(unavailable)return json({error:'配置存储暂不可用，请稍后再试'},503)
  try {
    if(login){
      const {token}=await input(req)
      if(!await matches(token,env.APP_TOKEN))return denied()
      return json({ok:true},200,{'Set-Cookie':await mint(env,origin)})
    }
    if(path==='/admin/api/config' && req.method==='GET')return json(publicView)
    if(path==='/admin/api/logout'&&req.method==='POST')return json({ok:true},200,clear)
    if(path==='/admin/api/test-upstream'&&req.method==='POST')return json(await probe(env))
    const kv=env.CONFIG_KV
    if(!kv)return json({error:'尚未绑定 CONFIG_KV'},503)
    if(path==='/admin/api/config'&&req.method==='PUT'){
      const delta=await input(req),values={...overrides}
      for(const [n,v] of Object.entries(delta))values[n]=validate(n,v)
      const version=crypto.randomUUID()
      await kv.put(configKey,JSON.stringify({values,version}))
      return json({ok:true,version})
    }
    if(path==='/admin/api/secret'&&req.method==='POST'){
      const {name,value}=await input(req)
      if(!secretNames.includes(name)||typeof value!=='string')throw new Invalid('密钥字段无效')
      if(!value)return json({ok:true,changed:false})
      if(!/^[!-~]{1,4096}$/.test(value)||name==='APP_TOKEN' && (value.length<32 || value.startsWith('v1.')))throw new Invalid('密钥不应包含空格，管理令牌至少 32 位且不能是临时票据')
      if(await matches(value,env[name==='APP_TOKEN'?'UPSTREAM_KEY':'APP_TOKEN']))throw new Invalid('两项密钥不能相同')
      if(await matches(value,env[name]))return json({ok:true,changed:false})
      const binding=name==='UPSTREAM_KEY'?{host:new URL(env.UPSTREAM_URL).host}:{}
      await kv.put(secretKey(name),JSON.stringify({value,...binding,modifiedAt:new Date().toISOString()}))
      const reauthenticate=name==='APP_TOKEN'
      return json({ok:true,changed:true,reauthenticate},200,reauthenticate?clear:{})
    }
    if(path==='/admin/api/reset'&&req.method==='POST'){
      if((await input(req)).confirm!==true)throw new Invalid('请确认恢复默认')
      await Promise.all([configKey,...secretNames.map(secretKey)].map(k=>kv.delete(k)))
      return json({ok:true,reauthenticate:true},200,clear)
    }
    return json({error:'不支持的操作'},404)
  }catch(e){return e instanceof Invalid?json({error:e.message},400):json({error:'存储失败，请稍后重试'},503)}
}
