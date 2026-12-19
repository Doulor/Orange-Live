import test from 'node:test'
import assert from 'node:assert/strict'
import gateway from './index.mjs'

class MemoryKV {
  data=new Map(); writes=0
  async get(k){ return this.data.get(k)??null }
  async put(k,v){this.writes++; this.data.set(k,v)}
  async delete(k){this.data.delete(k)}
}
const base='https://example.org'
let serial=0
function fixture(){
  const env={CONFIG_KV:new MemoryKV(),APP_TOKEN:crypto.randomUUID(),UPSTREAM_KEY:crypto.randomUUID(),AUTO_ACCESS:'on',MODEL:'test-model',VOICES:'Kore,Puck'}
  const ip=`192.0.2.${++serial}`
  const run=(path,method='GET',data,cookie='',extra={})=>gateway.fetch(new Request(base+path,{method,headers:{'CF-Connecting-IP':ip,Origin:base,'content-type':'application/json',Cookie:cookie,...extra},body: data===undefined?undefined:JSON.stringify(data)}),env)
  const login=(token=env.APP_TOKEN)=>run('/admin/login','POST',{token})
  const cookie=async(token)=>{const r=await login(token);assert.equal(r.status,200);return r.headers.get('set-cookie').split(';')[0]}
  const admin=async()=>{const c=await cookie();return (op='config',method='GET',data,extra)=>run('/admin/api/'+op,method,data,c,extra)}
  return {env,run,login,cookie,admin}
}
test('admin document is private and self-contained; all API endpoints require the cookie',async()=>{
  const {run,env}=fixture();const doc=await run('/admin');assert.equal(doc.status,200);assert.equal(doc.headers.get('cache-control'),'no-store')
  const html=await doc.text();assert.ok(!html.includes(env.APP_TOKEN));assert.doesNotMatch(html,/localStorage|<script[^>]+src=/);assert.match(html,/上游/)
  const ticket=(await (await run('/session','POST')).json()).access;assert.ok(ticket)
  for(const [op,m] of [['config','GET'],['config','PUT'],['secret','POST'],['test-upstream','POST'],['reset','POST'],['unknown','GET']]){
    for(const h of [{},{Authorization:'Bearer '+ticket},{Authorization:'Bearer '+env.APP_TOKEN}]){
      const r=await run('/admin/api/'+op,m,undefined,'',h);assert.equal(r.status,401);assert.equal(r.headers.get('Cache-Control'),'no-store')
    }
  }
  assert.equal((await run('/admin/login','POST',{token:ticket})).status,401)
  assert.equal((await run('/admin/login?token=ignored','POST',{token:env.APP_TOKEN})).status,401)
})
test('signed cookie expires and login is rate limited independently',async()=>{
  const {run,login}=fixture();const r=await login();const value=r.headers.get('set-cookie');assert.ok(value)
  for(const part of ['Secure','HttpOnly','SameSite=Strict','Max-Age=7200']) assert.ok(value.includes(part))
  const c=value.split(';')[0];assert.equal((await run('/admin/api/config','GET',undefined,c+'a')).status,401)
  for(let i=0;i<4;i++) assert.equal((await login('wrong')).status,401)
  assert.equal((await login()).status,429)
  const clock=Date.now;try{Date.now=()=>clock()+7200001;assert.equal((await run('/admin/api/config','GET',undefined,c)).status,401)}finally{Date.now=clock}
})
test('public values and sources only, KV wins and read failure falls back to env',async()=>{
  const {env,run,admin}=fixture();const api=await admin();const initial=await (await api()).json()
  assert.equal(initial.sources.MODEL,'env');assert.equal(initial.sources.TICKET_TTL,'default');assert.equal(initial.secrets.APP_TOKEN.set,true)
  for(const v of [env.APP_TOKEN,env.UPSTREAM_KEY])assert.ok(!JSON.stringify(initial).includes(v))
  assert.equal((await api('config','PUT',{MODEL:'new.model-1',TICKET_TTL:900})).status,200)
  const current=await (await api()).json();assert.equal(current.config.MODEL,'new.model-1');assert.equal(current.sources.MODEL,'kv')
  const pass=await (await run('/session','POST')).json();assert.equal(pass.expiresIn,900);assert.equal(pass.model,'new.model-1')
  assert.equal((await run('/live','GET',undefined,'',{Authorization:'Bearer '+pass.access})).status,426)
  env.CONFIG_KV.get=async()=>{throw Error('offline')};const after=await (await run('/session','POST')).json();assert.equal(after.model,env.MODEL)
})
test('invalid changes and cross-origin writes never touch storage',async()=>{
  const {env,admin}=fixture();const api=await admin()
  for(const [field,bad] of Object.entries({UPSTREAM_URL:['ws://x','wss://me:pwd@test','wss://test#frag','wss://test?key=bad'],MODEL:['models/x','a@b',''],VOICES:['','Kore,','A1'],AUTO_ACCESS:['yes'],ASR_HINTS:[0],TICKET_TTL:[59,901,65.1],SESSION_CAP_MIN:[0,121],RATE_LIMIT_PER_MIN:[0,121],APP_TOKEN:['bad']})){
    for(const value of bad){const r=await api('config','PUT',{[field]:value});assert.equal(r.status,400,field);assert.ok((await r.json()).error)}
  }
  assert.equal((await api('config','PUT',{MODEL:'other'},{Origin:'https://unrelated.example'})).status,403)
  assert.equal(env.CONFIG_KV.writes,0)
})
test('rate limit actually changes, access off blocks existing tickets, reset is explicit',async()=>{
  const {env,run,admin}=fixture();const api=await admin();assert.equal((await api('config','PUT',{RATE_LIMIT_PER_MIN:1})).status,200)
  const issue=()=>run('/session','POST');const t=(await (await issue()).json()).access;assert.ok(t);assert.equal((await issue()).status,429)
  const live=()=>run('/live','GET',undefined,'',{Authorization:'Bearer '+t});assert.equal((await live()).status,426);assert.equal((await live()).status,429)
  await api('config','PUT',{RATE_LIMIT_PER_MIN:9});assert.equal((await issue()).status,200)
  await api('config','PUT',{AUTO_ACCESS:'off'});assert.equal((await issue()).status,403);assert.equal((await live()).status,401)
  assert.equal((await api('reset','POST',{})).status,400);assert.equal((await api('reset','POST',{confirm:true})).status,200);assert.equal(env.CONFIG_KV.data.size,0)
})
test('rotation uses separate keys, redacts secrets and invalidates previous login and full access',async()=>{
  const {admin,login,env,run}=fixture();const api=await admin();const next=crypto.randomUUID();const key=crypto.randomUUID()
  assert.equal((await api('secret','POST',{name:'UPSTREAM_KEY',value:''})).status,200);assert.equal(env.CONFIG_KV.writes,0)
  await api('secret','POST',{name:'UPSTREAM_KEY',value:key});const response=await (await api()).json()
  assert.ok(response.secrets.UPSTREAM_KEY.modifiedAt);assert.ok(!JSON.stringify(response).includes(key))
  const r=await api('secret','POST',{name:'APP_TOKEN',value:next});assert.equal(r.status,200);assert.ok((await r.json()).reauthenticate)
  assert.equal((await api()).status,401);assert.equal((await login()).status,401);assert.equal((await login(next)).status,200)
  const config=v=>run('/config','GET',undefined,'',{Authorization:'Bearer '+v});assert.equal((await config(env.APP_TOKEN)).status,401);assert.equal((await config(next)).status,200)
  assert.ok(env.CONFIG_KV.data.size>=2);for(const record of env.CONFIG_KV.data.values())assert.ok(!(record.includes(next)&&record.includes(key)))
})
test('upstream keys stay bound to the configured origin across edits, rotation and reset',async()=>{
  const {admin,run}=fixture();const api=await admin()
  const url=u=>api('config','PUT',{UPSTREAM_URL:u})
  await url('wss://api.wnykrlly.cn/v1beta/another')
  assert.equal((await run('/session','POST')).status,200)
  await url('wss://voice.example/live')
  assert.equal((await (await api()).json()).secrets.UPSTREAM_KEY.set,false)
  assert.equal((await run('/session','POST')).status,503)
  assert.equal((await api('secret','POST',{name:'UPSTREAM_KEY',value:crypto.randomUUID()})).status,200)
  assert.equal((await run('/session','POST')).status,200)
  await url('wss://voice.example:8443/live')
  assert.equal((await run('/session','POST')).status,503)
  await api('reset','POST',{confirm:true})
  assert.equal((await run('/session','POST')).status,200)
})
test('upstream check waits for setup and sanitizes failure',async()=>{
  const {env,admin}=fixture();const api=await admin();const original=globalThis.fetch
  try {
    for(const ok of [true,false]){
      let closed=false;globalThis.fetch=async()=>({webSocket:Object.assign(new EventTarget(),{accept(){},close(){closed=true},send(raw){assert.ok(JSON.parse(raw).setup);queueMicrotask(()=>this.dispatchEvent(new MessageEvent('message',{data:JSON.stringify(ok?{setupComplete:{}}:{error:{message:env.UPSTREAM_KEY}})})))}})})
      const r=await api('test-upstream','POST',{});const v=await r.json();assert.equal(v.setupComplete,ok);assert.ok(v.elapsedMs>=0);assert.ok(closed);assert.ok(!JSON.stringify(v).includes(env.UPSTREAM_KEY))
    }
  }finally{globalThis.fetch=original}
})
