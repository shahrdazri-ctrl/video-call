import { rgbaToThumbHash, thumbHashToRGBA, thumbHashToAverageRGBA, thumbHashToApproximateAspectRatio } from './thumbhash.mjs'
function img(w, h, f) { const a = new Uint8Array(w*h*4); for (let y=0;y<h;y++) for (let x=0;x<w;x++){ const [r,g,b,al]=f(x,y,w,h); const i=(y*w+x)*4; a[i]=r;a[i+1]=g;a[i+2]=b;a[i+3]=al } return a }
const cases = {
  landscapeSunset: [100, 60, (x,y,w,h)=>[255*x/w, 80+100*y/h, 255-255*x/w, 255]],
  portraitAlpha: [50, 90, (x,y,w,h)=>[30, 200*y/h, 120, (x/w)*255]],
  squareRings: [64, 64, (x,y)=>{const d=Math.hypot(x-32,y-32); return [128+127*Math.sin(d/4), 128+127*Math.cos(d/6), 90, 255]}],
}
const out = []
for (const [name,[w,h,f]] of Object.entries(cases)) {
  const hash = rgbaToThumbHash(w,h,img(w,h,f))
  const dec = thumbHashToRGBA(hash)
  const avg = thumbHashToAverageRGBA(hash)
  out.push({ name, hash: Buffer.from(hash).toString('base64'), w: dec.w, h: dec.h, rgba: Buffer.from(dec.rgba).toString('base64'), avg, ratio: thumbHashToApproximateAspectRatio(hash) })
}
console.log(JSON.stringify(out, null, 1))
