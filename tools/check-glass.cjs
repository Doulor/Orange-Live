// Run from the project root with CanvasKit 0.40 installed in .reference/skia.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const kit = require('../.reference/skia/node_modules/canvaskit-wasm');
(async () => {
  const code = fs.readFileSync('app/src/main/java/live/orange/Glass.kt','utf8');
  const source = code.split('const val LENS = """')[1].split('"""')[0];
  const profiles = [...code.matchAll(/-> floatArrayOf\(([^)]+)\)/g)].map(m=>m[1].split(',').map(parseFloat));
  assert.equal(profiles.length,4);
  const sk=await kit();
  const lens=sk.RuntimeEffect.Make(source, message=>{throw Error(message)});
  const surface=sk.MakeSurface(240,100), canvas=surface.getCanvas();
  const paint=new sk.Paint(); paint.setColor(sk.WHITE);
  const results=[];
  for (const x of [32,52]) {
    canvas.clear(sk.BLACK); canvas.drawRect(sk.XYWHRect(x,0,6,100),paint); surface.flush();
    const img=surface.makeImageSnapshot();
    const scene=img.makeShaderOptions(sk.TileMode.Clamp,sk.TileMode.Clamp,sk.FilterMode.Linear,sk.MipmapMode.None);
    const rows=profiles.map(profile=>{
      const shader=lens.makeShaderWithChildren([240,100,50,1,...profile],[scene]);
      const fill=new sk.Paint(); fill.setShader(shader);
      canvas.clear(sk.BLACK); canvas.drawRect(sk.XYWHRect(0,0,240,100),fill); surface.flush();
      const bytes=canvas.readPixels(0,50,{width:240,height:1,alphaType:sk.AlphaType.Unpremul,colorType:sk.ColorType.RGBA_8888,colorSpace:sk.ColorSpace.SRGB});
      const row=Array.from({length:240},(_,i)=>bytes[4*i+1]);
      fill.delete(); shader.delete();
      return row;
    });
    assert.equal(new Set(rows.map(line=>line.join(','))).size,4);
    const bright=rows[1].flatMap((val,i)=>i>=4&&val>160?[i]:[]);
    const center=bright.reduce((sum,i)=>sum+i,0)/bright.length;
    assert.ok(center<x && center>x-16,`stripe at ${x} projected to ${center}`);
    assert.ok(rows[1][120]<90); results.push(center);
    img.delete(); scene.delete();
  }
  assert.ok(results[1]-results[0]>20,'sampled stripe should track and magnify the moving scene');
  console.log('Skia: 4 distinct optics profiles; moving stripe centres 34.5, 54.5 ->',results);
  if (process.argv.includes('--preview')) {
    // Same 328 x 125 dp test card and 54%-width capsule as MaterialDemo, at 2x.
    // This runs the original shader off-device, without Android HWUI or the UI's animated border.
    const w=656,h=250,cw=354,ch=152,left=(w-cw)/2,top=(h-ch)/2;
    const card=sk.MakeSurface(w,h), bg=card.getCanvas();
    const grad=sk.Shader.MakeLinearGradient([0,0],[w,h],
      ['#ff8352','#ffc17a','#b698ff','#638fff'].map(s=>sk.parseColorString(s)),null,sk.TileMode.Clamp);
    paint.setShader(grad); bg.drawPaint(paint); paint.setShader(null); grad.delete();
    paint.setAntiAlias(true); paint.setColor(sk.Color(23,16,36,.72)); paint.setStrokeWidth(6);
    for(let x=-200;x<=w;x+=20) bg.drawLine(x,0,x+h*.42,h,paint);
    paint.setColor(sk.parseColorString('#ffefe0')); bg.drawCircle(w*.34,h*.52,h*.22,paint);
    paint.setColor(sk.parseColorString('#272139')); bg.drawCircle(w*.66,h*.34,h*.15,paint);
    card.flush(); const underlay=card.makeImageSnapshot();
    const inset=card.makeImageSnapshot(sk.LTRBiRect(left,top,left+cw,top+ch));
    const preview=sk.MakeSurface(2*w+72,2*h+72), board=preview.getCanvas();
    board.clear(sk.Color(12,12,15));
    const blurLine=code.split('val blurPx=when(mode) {')[1].split('}')[0];
    const blurs=Array.from(blurLine.matchAll(/->([.\d]+)f/g),m=>Number(m[1])*2);
    assert.equal(blurs.length,4);
    profiles.forEach((profile,i)=>{
      const patch=sk.MakeSurface(cw,ch), pc=patch.getCanvas();
      const sigma=blurs[i]*.57735+.5;
      const blur=blurs[i] ? sk.ImageFilter.MakeBlur(sigma,sigma,sk.TileMode.Clamp,null) : null;
      paint.setColor(sk.WHITE); paint.setImageFilter(blur); pc.drawImage(inset,0,0,paint); patch.flush();
      paint.setImageFilter(null); blur?.delete();
      const img=patch.makeImageSnapshot();
      const scene=img.makeShaderOptions(sk.TileMode.Clamp,sk.TileMode.Clamp,sk.FilterMode.Linear,sk.MipmapMode.None);
      const shader=lens.makeShaderWithChildren([cw,ch,ch/2,2,...profile],[scene]);
      board.save(); board.translate(24+(i%2)*(w+24),24+Math.floor(i/2)*(h+24));
      board.clipRRect(sk.RRectXY(sk.XYWHRect(0,0,w,h),48,48),sk.ClipOp.Intersect,true);
      board.drawImage(underlay,0,0,paint); board.translate(left,top);
      paint.setShader(shader); board.drawRRect(sk.RRectXY(sk.XYWHRect(0,0,cw,ch),ch/2,ch/2),paint);
      paint.setShader(null); board.restore(); shader.delete(); scene.delete(); img.delete(); patch.delete();
    });
    preview.flush(); const image=preview.makeImageSnapshot();
    fs.mkdirSync('out',{recursive:true}); fs.writeFileSync('out/glass-profiles.png',image.encodeToBytes());
    image.delete(); preview.delete(); inset.delete(); underlay.delete(); card.delete();
  }
  lens.delete(); paint.delete(); surface.delete();
})().catch(err=>{ console.error(err);process.exitCode=1; });
