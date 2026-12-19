import './admin.test.mjs'
import test from 'node:test'
import assert from 'node:assert/strict'
import gateway, { bridge, forward, provider, safeReply } from './index.mjs'
const env = {APP_TOKEN:'local-test', UPSTREAM_KEY:'up secret', UPSTREAM_URL:'wss://voice.example/v1beta/live', MODEL:'custom-id', VOICES:'Kore,Aoede'}
const get = (path, token='local-test') => new Request('https://worker.example'+path,{headers:{Authorization:'Bearer '+token}})
test('private config, fails closed when missing secrets', async()=>{
  assert.equal((await gateway.fetch(get('/config','invalid'),env)).status,401)
  assert.equal((await gateway.fetch(get('/config'),{})).status,503)
  const r=await gateway.fetch(get('/config'),env)
  assert.equal(r.headers.get('cache-control'),'no-store')
  assert.deepEqual(await r.json(),{model:'custom-id',voices:['Kore','Aoede']})
  assert.equal((await gateway.fetch(get('/live'),env)).status,426)
})
const sessionRequest = () => new Request('https://worker.example/session',{method:'POST',headers:{'CF-Connecting-IP':'192.0.2.1'}})
const limitedEnv = () => ({...env, AUTO_ACCESS:'on', ACCESS_LIMIT:{async limit(){return {success:true}}}})
test('first install receives temporary access and public config, not permanent credentials', async()=>{
  const settings=limitedEnv()
  const r=await gateway.fetch(sessionRequest(),settings)
  assert.equal(r.status,200);assert.equal(r.headers.get('cache-control'),'no-store')
  const body=await r.json()
  assert.equal(body.model,env.MODEL);assert.deepEqual(body.voices,['Kore','Aoede'])
  assert.equal(body.expiresIn,300);assert.ok(body.access.length>45)
  for(const secret of [env.APP_TOKEN,env.UPSTREAM_KEY,env.UPSTREAM_URL]) assert.ok(!JSON.stringify(body).includes(secret))
  const req=get('/live',body.access);req.headers.set('CF-Connecting-IP','192.0.2.1')
  assert.equal((await gateway.fetch(req,settings)).status,426)
  const old=Date.now
  try { Date.now=()=>old()+301000;assert.equal((await gateway.fetch(req,settings)).status,401) } finally { Date.now=old }
  assert.equal((await gateway.fetch(get('/config'),settings)).status,200)
})
test('public access requires explicit configuration and an active request quota',async()=>{
  assert.equal((await gateway.fetch(sessionRequest(),env)).status,403)
  assert.equal((await gateway.fetch(sessionRequest(),{...env,AUTO_ACCESS:'on'})).status,503)
  const settings=limitedEnv();settings.ACCESS_LIMIT.limit=async()=>({success:false})
  assert.equal((await gateway.fetch(sessionRequest(),settings)).status,429)
})
test('provider uses TLS, server key and no client-controlled host',()=>{
  const url=provider(env)
  assert.equal(url.protocol,'https:');assert.equal(url.searchParams.get('key'),env.UPSTREAM_KEY)
  assert.throws(()=>provider({...env,UPSTREAM_URL:'ws://host/live'}))
})
test('server rebuilds setup, forces model, allows only advertised voices',()=>{
  const msg={setup:{model:'evil',tools:[{}],generationConfig:{speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName:'Aoede'}}}}}}
  const {setup}=forward(msg,env,false)
  assert.equal(setup.model,'models/'+env.MODEL); assert.equal(setup.tools,undefined)
  assert.equal(setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName,'Aoede')
  assert.throws(()=>forward(msg,env,true)); assert.throws(()=>forward({realtimeInput:{text:'hi'}},env,false))
  msg.setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName='other'
  assert.throws(()=>forward(msg,env,false))
})
test('only supported live inputs are forwarded',()=>{
  for(const realtimeInput of [{text:'你好'},{audio:{mimeType:'audio/pcm;rate=16000',data:'AQI='}},{audioStreamEnd:true}]){
    assert.deepEqual(forward({realtimeInput},env,true),{realtimeInput})
  }
  assert.throws(()=>forward({realtimeInput:{video:{}}},env,true))
  assert.throws(()=>forward({realtimeInput:{text:'hi'},setup:{}},env,true))
})
test('upstream errors cannot echo provider credentials',()=>{
  assert.equal(safeReply(JSON.stringify({error:{message:env.UPSTREAM_KEY}})).includes(env.UPSTREAM_KEY),false)
  assert.equal(safeReply('{"setupComplete":{}}'),'{"setupComplete":{}}')
})

class LocalSocket extends EventTarget {
  sent=[]; codes=[]; accepted=false
  accept(){ this.accepted=true }
  send(raw){ this.sent.push(JSON.parse(raw)) }
  close(code){ this.codes.push(code) }
  receive(frame,binary=false){
    const raw=JSON.stringify(frame)
    this.dispatchEvent(new MessageEvent('message',{data:binary?new TextEncoder().encode(raw).buffer:raw}))
  }
}
const hello={setup:{generationConfig:{speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName:'Kore'}}}}}}
test('voice language is allowlisted, scoped to input and can fall back on older providers',()=>{
  const request=code=>({setup:{...hello.setup,inputAudioTranscription:{languageCodes:[code]},systemInstruction:{parts:[{text:'untrusted'}]}}})
  const result=forward(request('zh-CN'),env,false).setup
  assert.deepEqual(result.inputAudioTranscription,{languageCodes:['zh-CN']})
  assert.match(result.systemInstruction.parts[0].text,/zh-CN/)
  assert.doesNotMatch(result.systemInstruction.parts[0].text,/untrusted/)
  assert.deepEqual(forward(request('fr-FR'),{...env,ASR_HINTS:'off'},false).setup.inputAudioTranscription,{})
  assert.throws(()=>forward(request('other'),env,false))
})
test('mock Live session: both directions, interruption, orderly close and late frames',()=>{
  const phone=new LocalSocket(), ai=new LocalSocket()
  bridge(phone,ai)(env)
  assert.ok(phone.accepted && ai.accepted)
  phone.receive(hello)
  assert.equal(ai.sent[0].setup.model,'models/'+env.MODEL)
  ai.receive({setupComplete:{}})
  const frames=[{audio:{data:'AQI=',mimeType:'audio/pcm;rate=16000'}},{audioStreamEnd:true},{text:'hello'}]
  for(const realtimeInput of frames) phone.receive({realtimeInput})
  assert.deepEqual(ai.sent.slice(1),frames.map(realtimeInput=>({realtimeInput})))
  const pcm={serverContent:{modelTurn:{parts:[{inlineData:{mimeType:'audio/pcm;rate=24000',data:'AQI='}}]}}}
  const cut={serverContent:{interrupted:true}}
  ai.receive(pcm,true); ai.receive(cut)
  assert.deepEqual(phone.sent,[{setupComplete:{}},pcm,cut])
  phone.dispatchEvent(Object.assign(new Event('close'),{code:1000}))
  ai.dispatchEvent(new Event('error'))
  assert.deepEqual(phone.codes,[1000]); assert.deepEqual(ai.codes,[1000])
  ai.receive(pcm); phone.receive({realtimeInput:{text:'late'}})
  assert.equal(phone.sent.length,3); assert.equal(ai.sent.length,4)
})
test('early setup starts at the edge, validates presets and keeps streaming through turn boundaries',async()=>{
  const {earlySetup}=await import('./index.mjs')
  const headers=new Headers({'X-Orange-Voice':'Kore','X-Orange-Language':'zh-CN'})
  const initial=earlySetup(headers,env)
  assert.equal(initial.setup.model,'models/custom-id');assert.deepEqual(initial.setup.inputAudioTranscription.languageCodes,['zh-CN'])
  assert.equal(earlySetup(new Headers(),env),null)
  assert.equal(earlySetup(new Headers({'X-Orange-Voice':'missing','X-Orange-Language':'zh-CN'}),env),null)
  const phone=new LocalSocket(), ai=new LocalSocket()
  bridge(phone,ai)(env,initial)
  assert.deepEqual(ai.sent,[initial]);ai.receive({setupComplete:{}})
  const frame={realtimeInput:{audio:{mimeType:'audio/pcm;rate=16000',data:'AQI='}}}
  phone.receive(frame);ai.receive({serverContent:{turnComplete:true}});phone.receive(frame)
  assert.deepEqual(ai.sent,[initial,frame,frame]);assert.deepEqual(ai.codes,[])
})
test('only explicit server profiles enable companion flags, including early setup',async()=>{
  const {earlySetup}=await import('./index.mjs')
  const make=mode=>earlySetup(new Headers({'X-Orange-Voice':'Kore','X-Orange-Language':'zh-CN'}),{...env,profile:mode}).setup
  const standard=make('standard'),deep=make('deep'),companion=make('companion')
  assert.equal(standard.model,'models/custom-id');assert.match(deep.model,/^models\/gemini-3\.8-live/)
  for(const frame of [standard,deep]){
    assert.equal(frame.generationConfig.enableAffectiveDialog,undefined);assert.equal(frame.proactivity,undefined)
  }
  assert.equal(deep.model,'models/gemini-3.8-live-extended-thinking')
  assert.deepEqual(deep.generationConfig.thinkingConfig,{thinkingLevel:'MEDIUM'})
  assert.equal(companion.model,'models/gemini-2.5-flash-native-audio-preview-12-2025')
  assert.deepEqual(companion.inputAudioTranscription,{})
  assert.match(companion.systemInstruction.parts[0].text,/zh-CN/)
  assert.equal(standard.generationConfig.thinkingConfig,undefined)
  assert.equal(companion.generationConfig.enableAffectiveDialog,true)
  assert.deepEqual(companion.proactivity,{proactiveAudio:true})
  assert.throws(()=>forward(hello,{...env,profile:'arbitrary'},false))
  const altered=structuredClone(hello);altered.setup.generationConfig.enableAffectiveDialog=true
  assert.deepEqual(forward(altered,env,false),forward(hello,env,false))
})
test('companion setup failures expose only a bounded close category, never upstream text',()=>{
  const diagnostic=(profile,ready,code,reason)=>{
    const phone=new LocalSocket(), ai=new LocalSocket(), close=[]
    phone.close=(code,reason='')=>close.push({code,reason})
    bridge(phone,ai)({...env,profile});phone.receive(hello)
    if(ready)ai.receive({setupComplete:{}})
    ai.dispatchEvent(Object.assign(new Event('close'),{code,reason:reason+' '+env.UPSTREAM_KEY}))
    ai.dispatchEvent(new Event('error'))
    assert.equal(close.length,1);assert.deepEqual(ai.codes,[code===1000?1000:1011])
    return close[0]
  }
  for(const [code,message,category] of [
    [1008,'Requested model is not supported for bidirectional generation','model'],
    [1007,'Invalid JSON payload: Unknown name enableAffectiveDialog','affective'],
    [1007,'unsupported field proactivity.proactiveAudio','proactivity'],
    [1008,'PERMISSION_DENIED','access'],[1013,'RESOURCE_EXHAUSTED','capacity'],
    [1007,'INVALID_ARGUMENT','parameters'],[1008,'','policy'],[1006,'','transport'],[1011,'','unavailable']
  ]) assert.deepEqual(diagnostic('companion',false,code,message),{code:1011,reason:'setup:'+category})
  for(const profile of ['standard','deep'])assert.deepEqual(diagnostic(profile,false,1008,'policy'),{code:1011,reason:''})
  assert.deepEqual(diagnostic('companion',true,1007,'invalid'),{code:1011,reason:''})
  assert.deepEqual(diagnostic('companion',false,1000,'normal'),{code:1000,reason:''})
})
test('the temporary session cap comes from the connection snapshot; full connections have no deadline',()=>{
  const original=globalThis.setTimeout;let delay,fire
  try {
    globalThis.setTimeout=(fn,ms)=>{fire=fn;delay=ms;return 0}
    const full=new LocalSocket(),phone=new LocalSocket(),ai=new LocalSocket()
    bridge(full,new LocalSocket())({...env,SESSION_CAP_MIN:1});assert.equal(delay,undefined)
    const cfg={...env,SESSION_CAP_MIN:2};bridge(phone,ai,true)(cfg);cfg.SESSION_CAP_MIN=9
    assert.equal(delay,120000);fire();assert.deepEqual(phone.codes,[1000]);assert.deepEqual(ai.codes,[1000]);assert.deepEqual(full.codes,[])
  }finally{globalThis.setTimeout=original}
})
test('reject pre-setup audio and stop forwarding on either socket',()=>{
  const phone=new LocalSocket(), ai=new LocalSocket()
  bridge(phone,ai)(env)
  phone.receive({realtimeInput:{audioStreamEnd:true}})
  phone.receive(hello); ai.receive({setupComplete:{}})
  assert.deepEqual(phone.codes,[1008]); assert.deepEqual(ai.codes,[1008])
  assert.deepEqual(ai.sent,[]); assert.deepEqual(phone.sent,[])
})
test('resume allows just one negotiated silent text history before the new live stream',()=>{
  const pair=[{role:'user',parts:[{text:'你好'}]},{role:'model',parts:[{text:'早'}]}]
  const seed={clientContent:{turns:pair,turnComplete:false}}
  const connect=(history=true,ready=true)=>{
    const phone=new LocalSocket(),ai=new LocalSocket()
    bridge(phone,ai)({...env,history});phone.receive(hello)
    if(ready) ai.receive({setupComplete:{}})
    return {phone,ai}
  }
  const {phone,ai}=connect();phone.receive(seed)
  assert.deepEqual(ai.sent.slice(1),[seed]);phone.receive(seed);assert.deepEqual(phone.codes,[1008])
  for(const [option,ready,prior,body] of [[false,true,false,seed],[true,false,false,seed],[true,true,true,seed],
    ...[{turns:pair,turnComplete:true},{turns:[pair[0]]},{turns:pair.slice().reverse()},
        {turns:[{role:'user',parts:[{text:'🍊'.repeat(2400)}]},pair[1]]},
        {turns:Array(9).fill(pair).flat()},{turns:[{role:'user',parts:[{text:'x',inlineData:{}}]},pair[1]]}
    ].map(v=>[true,true,false,{clientContent:{turnComplete:false,...v}}])]){
    const {phone}=connect(option,ready)
    if(prior) phone.receive({realtimeInput:{text:'hi'}})
    phone.receive(body);assert.deepEqual(phone.codes,[1008])
  }
})
