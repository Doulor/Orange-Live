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
test('reject pre-setup audio and stop forwarding on either socket',()=>{
  const phone=new LocalSocket(), ai=new LocalSocket()
  bridge(phone,ai)(env)
  phone.receive({realtimeInput:{audioStreamEnd:true}})
  phone.receive(hello); ai.receive({setupComplete:{}})
  assert.deepEqual(phone.codes,[1008]); assert.deepEqual(ai.codes,[1008])
  assert.deepEqual(ai.sent,[]); assert.deepEqual(phone.sent,[])
})
