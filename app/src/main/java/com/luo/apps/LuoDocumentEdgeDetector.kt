package com.luo.apps

import android.graphics.Bitmap
import kotlin.math.*

/** Offline document boundary detector ported from Luo PDF's CV core.
 * Runs on a bounded grayscale copy; no network, ML model, or third-party runtime required.
 */
internal object LuoDocumentEdgeDetector {
    data class Result(val corners: List<Pair<Float, Float>>, val score: Float, val support: List<Float>)
    private data class Line(val t: Int, val rho: Float, val votes: Int, val nx: Float, val ny: Float, var coverage: Float = 0f)
    private data class EdgeMap(val values: ByteArray, val count: Int)
    private data class QuadScore(val points: Array<Point>, val score: Double, val support: List<Float>, val areaFraction: Double)
    private data class Point(val x: Double, val y: Double)
    private data class FittedLine(val px: Double, val py: Double, val dx: Double, val dy: Double)
    private const val MAX_DETECT_PIXELS = 6_000_000L
    private const val MAX_DETECT_DIMENSION = 8_192
    private val cosTable = FloatArray(180) { cos(Math.toRadians(it.toDouble())).toFloat() }
    private val sinTable = FloatArray(180) { sin(Math.toRadians(it.toDouble())).toFloat() }

    fun detect(bitmap: Bitmap, coarseSide: Int = 300, refineSide: Int = 960): Result? {
        if (bitmap.width < 80 || bitmap.height < 80 ||
            coarseSide !in 80..600 || refineSide !in 160..1600) return null
        val scale = min(1.0, refineSide.toDouble() / max(bitmap.width, bitmap.height))
        val rw = max(8, (bitmap.width * scale).roundToInt())
        val rh = max(8, (bitmap.height * scale).roundToInt())
        val pixels = IntArray(rw * rh)
        val matrix = android.graphics.Matrix().apply { setScale(rw.toFloat() / bitmap.width, rh.toFloat() / bitmap.height) }
        val working = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        try { working.getPixels(pixels, 0, rw, 0, 0, rw, rh) } finally { if (working !== bitmap) working.recycle() }
        val gray = ByteArray(pixels.size) { i ->
            val c = pixels[i]; (((c ushr 16 and 255) * 77 + (c ushr 8 and 255) * 150 + (c and 255) * 29) ushr 8).toByte()
        }
        pixels.fill(0)
        return detectGrayHQ(gray, rw, rh, coarseSide)
    }

    internal fun detectGrayHQ(gray: ByteArray, width: Int, height: Int, coarseSide: Int = 300): Result? {
        if (!isSafeInput(gray.size, width, height) || coarseSide !in 80..600) return null
        val factor = min(1.0, coarseSide.toDouble() / max(width, height))
        val cw = max(8, (width * factor).roundToInt()); val ch = max(8, (height * factor).roundToInt())
        val coarse = if (factor >= .999) gray else downscale(gray, width, height, cw, ch)
        val found = detectGray(coarse, cw, ch) ?: return null
        val sx = width.toDouble() / cw; val sy = height.toDouble() / ch
        val coarseQuad = found.points.map { Point(it.x * sx, it.y * sy) }.toTypedArray()
        val fullEdges = edges(blur(gray, width, height, 2), width, height)
        val refined = order(refine(fullEdges.values, width, height, coarseQuad))
        return Result(refined.map { (it.x / width).toFloat().coerceIn(0f, 1f) to (it.y / height).toFloat().coerceIn(0f, 1f) }, found.score.toFloat(), found.support)
    }

    internal fun detectGrayCorners(gray: ByteArray, width: Int, height: Int): List<Pair<Float, Float>>? {
        if (!isSafeInput(gray.size, width, height)) return null
        val found = detectGray(gray, width, height) ?: return null
        return order(found.points).map { (it.x / width).toFloat() to (it.y / height).toFloat() }
    }

    private fun isSafeInput(byteCount: Int, width: Int, height: Int): Boolean {
        if (width < 80 || height < 80 ||
            width > MAX_DETECT_DIMENSION || height > MAX_DETECT_DIMENSION) return false
        val pixelCount = width.toLong() * height.toLong()
        return pixelCount <= MAX_DETECT_PIXELS && pixelCount == byteCount.toLong()
    }

    private fun downscale(src: ByteArray, w: Int, h: Int, nw: Int, nh: Int): ByteArray {
        val out = ByteArray(nw * nh)
        for (y in 0 until nh) for (x in 0 until nw) {
            val x0 = x * w / nw; val x1 = max(x0 + 1, (x + 1) * w / nw)
            val y0 = y * h / nh; val y1 = max(y0 + 1, (y + 1) * h / nh)
            var sum = 0; var n = 0
            for (yy in y0 until min(h, y1)) for (xx in x0 until min(w, x1)) { sum += src[yy * w + xx].toInt() and 255; n++ }
            out[y * nw + x] = (sum / max(1, n)).toByte()
        }
        return out
    }

    private fun blur(input: ByteArray, w: Int, h: Int, passes: Int): ByteArray {
        var a = input.copyOf(); val b = ByteArray(w * h)
        repeat(passes) {
            for (y in 0 until h) for (x in 0 until w) {
                val row = y * w; val l = max(0, x - 1); val r = min(w - 1, x + 1)
                b[row + x] = (((a[row + l].toInt() and 255) + 2 * (a[row + x].toInt() and 255) + (a[row + r].toInt() and 255) + 2) shr 2).toByte()
            }
            for (y in 0 until h) for (x in 0 until w) {
                val u = max(0, y - 1) * w; val d = min(h - 1, y + 1) * w; val row = y * w
                a[row + x] = (((b[u + x].toInt() and 255) + 2 * (b[row + x].toInt() and 255) + (b[d + x].toInt() and 255) + 2) shr 2).toByte()
            }
        }
        return a
    }

    private fun edges(g: ByteArray, w: Int, h: Int): EdgeMap {
        val n = w * h; val mag = FloatArray(n); val ang = ByteArray(n); val hist = IntArray(512); var total = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = (u(g[i-w+1]) + 2*u(g[i+1]) + u(g[i+w+1])) - (u(g[i-w-1]) + 2*u(g[i-1]) + u(g[i+w-1]))
            val gy = (u(g[i+w-1]) + 2*u(g[i+w]) + u(g[i+w+1])) - (u(g[i-w-1]) + 2*u(g[i-w]) + u(g[i-w+1]))
            val m = hypot(gx.toDouble(), gy.toDouble()).toFloat() * .25f; mag[i] = m
            var a = Math.toDegrees(atan2(gy.toDouble(), gx.toDouble())).toInt(); if (a < 0) a += 180; a = (a + .5).toInt() % 180
            ang[i] = a.toByte(); hist[min(511, m.toInt())]++; total++
        }
        var cum = 0; var median = 0
        for (i in hist.indices) { cum += hist[i]; if (cum >= total * .5) { median = i; break } }
        val threshold = max(7, 3 * median + 3); val out = ByteArray(n); var count = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x; val m = mag[i]; if (m < threshold) continue
            val a = u(ang[i]); val q = (((a + 22.5) / 45).toInt()) and 3
            val offset = when(q) { 0 -> 1; 1 -> w + 1; 2 -> w; else -> w - 1 }
            if (m > mag[i - offset] && m >= mag[i + offset]) { out[i] = (a + 1).toByte(); count++ }
        }
        return EdgeMap(out, count)
    }

    private fun dilate(src: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
        val out = ByteArray(src.size)
        for (y in 0 until h) for (x in 0 until w) { val v = src[y*w+x]; if (v.toInt() == 0) continue
            for (dy in -radius..radius) { val yy=y+dy; if (yy !in 0 until h) continue
                for (dx in -radius..radius) { val xx=x+dx; if (xx in 0 until w) out[yy*w+xx]=v }
            }
        }
        return out
    }

    private fun hough(emap: ByteArray, w: Int, h: Int, dil: ByteArray): List<Line> {
        val diag = ceil(hypot(w.toDouble(), h.toDouble())).toInt(); val rSize = 2*diag+1
        val acc = IntArray(180*rSize); val minVotes = max(10.0, .12*min(w,h)).toInt()
        for (y in 0 until h) for (x in 0 until w) { val v=u(emap[y*w+x]); if(v==0) continue; val a=v-1
            for(k in -2..2) { var t=a+k; if(t<0)t+=180 else if(t>=180)t-=180; val rho=x*cosTable[t]+y*sinTable[t]; val ri=(rho+diag+.5f).toInt(); if(ri in 0 until rSize) acc[t*rSize+ri]++ }
        }
        val smooth=IntArray(acc.size)
        for(t in 0 until 180) for(r in 0 until rSize) { val i=t*rSize+r; smooth[i]=acc[i]+(if(r>0)acc[i-1] else 0)+(if(r<rSize-1)acc[i+1] else 0) }
        data class Peak(val t:Int,val rho:Float,val v:Int)
        val peaks=ArrayList<Peak>(); val wr=max(3,(.008*max(w,h)).roundToInt())
        for(t in 0 until 180) for(r in 0 until rSize) { val i=t*rSize+r; val v=smooth[i]; if(v<minVotes)continue; var best=true
            loop@ for(dt in -4..4) { var tt=t+dt; var flip=false; if(tt<0){tt+=180;flip=true}else if(tt>=180){tt-=180;flip=true}
                for(dr in -wr..wr) { if(dt==0&&dr==0)continue; val rr=if(flip)rSize-1-(r+dr) else r+dr; if(rr !in 0 until rSize)continue; val ni=tt*rSize+rr; if(smooth[ni]>v || (smooth[ni]==v && ni<i)){best=false;break@loop} }
            }
            if(best)peaks.add(Peak(t,(r-diag).toFloat(),v))
        }
        peaks.sortByDescending { it.v }; val lines=peaks.take(64).map { Line(it.t,it.rho,it.v,cosTable[it.t],sinTable[it.t]) }.toMutableList()
        lines.forEach { it.coverage=lineCoverage(dil,w,h,it) }; lines.sortByDescending { it.votes*it.coverage*it.coverage }
        return lines.take(26)
    }

    private fun lineCoverage(dil:ByteArray,w:Int,h:Int,l:Line):Float {
        val dx=-l.ny; val dy=l.nx; val px=l.rho*l.nx; val py=l.rho*l.ny; var lo=-1e9; var hi=1e9; val m=1.0
        if(abs(dx)>1e-9){var a=(m-px)/dx;var b=(w-1-m-px)/dx;if(a>b){val t=a;a=b;b=t};lo=max(lo,a);hi=min(hi,b)}else if(px<m||px>w-1-m)return 0f
        if(abs(dy)>1e-9){var a=(m-py)/dy;var b=(h-1-m-py)/dy;if(a>b){val t=a;a=b;b=t};lo=max(lo,a);hi=min(hi,b)}else if(py<m||py>h-1-m)return 0f
        if(hi-lo<8)return 0f; var hits=0;var first=-1;var last=-1;var idx=0;var s=lo
        while(s<=hi){val x=(px+dx*s).roundToInt();val y=(py+dy*s).roundToInt();val v=u(dil[y*w+x]);if(v>0){var d=abs((v-1)-l.t);if(d>90)d=180-d;if(d<=22){hits++;if(first<0)first=idx;last=idx}};idx++;s+=2.0}
        return if(hits<5)0f else hits.toFloat()/(last-first+1)
    }

    private fun detectGray(gray:ByteArray,w:Int,h:Int):QuadScore? {
        val g=blur(gray,w,h,2);val e=edges(g,w,h);if(e.count<40)return null
        val dil=dilate(e.values,w,h,max(1,(max(w,h)*.007).roundToInt()));val lines=hough(e.values,w,h,dil);if(lines.size<4)return null
        val cx=w/2.0;val cy=h/2.0;val minSep=.2*min(w,h);val pairs=ArrayList<Pair<Int,Int>>()
        for(i in lines.indices)for(j in i+1 until lines.size){val a=lines[i];val b=lines[j];var da=abs(a.t-b.t);if(da>90)da=180-da;if(da>28)continue
            val sign=if(a.nx*b.nx+a.ny*b.ny<0)-1f else 1f;val rho2=b.rho*sign;val nx2=b.nx*sign;val ny2=b.ny*sign
            val d1=a.rho-(cx*a.nx+cy*a.ny);val d2=rho2-(cx*nx2+cy*ny2);if(abs(d1-d2)<minSep)continue;pairs.add(i to j)
        }
        var best:QuadScore?=null
        for(a in pairs.indices)for(b in a+1 until pairs.size){val p=pairs[a];val q=pairs[b];if(p.first==q.first||p.first==q.second||p.second==q.first||p.second==q.second)continue
            var dt=abs(lines[p.first].t-lines[q.first].t);if(dt>90)dt=180-dt;if(dt<38)continue
            val pts=listOf(intersect(lines[p.first],lines[q.first]),intersect(lines[p.first],lines[q.second]),intersect(lines[p.second],lines[q.second]),intersect(lines[p.second],lines[q.first]))
            if(pts.any{it==null})continue
            val score=eval(pts.filterNotNull().toTypedArray(),w,h,g,dil)?:continue;if(best==null||score.score>best!!.score)best=score
        }
        val found=best?:return null;val refined=order(refine(e.values,w,h,found.points));return found.copy(points=refined)
    }

    private fun intersect(a:Line,b:Line):Point?{val det=a.nx*b.ny-a.ny*b.nx;if(abs(det)<.12)return null;return Point(((a.rho*b.ny-b.rho*a.ny)/det).toDouble(),((a.nx*b.rho-b.nx*a.rho)/det).toDouble())}
    private fun area(p:Array<Point>):Double{var s=0.0;for(i in p.indices){val j=(i+1)%p.size;s+=p[i].x*p[j].y-p[j].x*p[i].y};return s/2}
    private fun distance(a:Point,b:Point)=hypot(a.x-b.x,a.y-b.y)
    private fun convex(p:Array<Point>):Boolean{var sign=0;for(i in p.indices){val a=p[i];val b=p[(i+1)%4];val c=p[(i+2)%4];val cr=(b.x-a.x)*(c.y-b.y)-(b.y-a.y)*(c.x-b.x);if(abs(cr)<1e-6)return false;val s=if(cr>0)1 else -1;if(sign==0)sign=s else if(sign!=s)return false};return true}
    private fun angle(a:Point,b:Point,c:Point):Double{val ux=a.x-b.x;val uy=a.y-b.y;val vx=c.x-b.x;val vy=c.y-b.y;return Math.toDegrees(acos(((ux*vx+uy*vy)/(hypot(ux,uy)*hypot(vx,vy))).coerceIn(-1.0,1.0)))}
    private fun sideSupport(dil:ByteArray,w:Int,h:Int,a:Point,b:Point):Float{val len=distance(a,b);val steps=max(8,(len/2).toInt());val dx=(b.x-a.x)/len;val dy=(b.y-a.y)/len;var hit=0;var n=0;val nang=((Math.toDegrees(atan2(dy,dx))+90)%180+180)%180
        for(s in 0 until steps){val x=(a.x+(b.x-a.x)*(s+.5)/steps).roundToInt();val y=(a.y+(b.y-a.y)*(s+.5)/steps).roundToInt();if(x<1||y<1||x>w-2||y>h-2)continue;n++;val v=u(dil[y*w+x]);if(v>0){var d=abs((v-1)-nang);if(d>90)d=180-d;if(d<=22)hit++}}
        return if(n<6)0f else hit.toFloat()/n
    }
    private fun contrast(g:ByteArray,w:Int,h:Int,a:Point,b:Point,off:Int):Double{val len=distance(a,b);val steps=max(6,(len/4).toInt());val dx=(b.x-a.x)/(len+1e-9);val dy=(b.y-a.y)/(len+1e-9);val ix=-dy;val iy=dx;var sum=0.0;var n=0
        for(s in 0 until steps){val x=a.x+(b.x-a.x)*(s+.5)/steps;val y=a.y+(b.y-a.y)*(s+.5)/steps;val xi=(x+ix*off).roundToInt();val yi=(y+iy*off).roundToInt();val xo=(x-ix*off).roundToInt();val yo=(y-iy*off).roundToInt();if(xi !in 0 until w||xo !in 0 until w||yi !in 0 until h||yo !in 0 until h)continue;sum+=u(g[yi*w+xi])-u(g[yo*w+xo]);n++};return if(n==0)0.0 else sum/n
    }
    private fun eval(input:Array<Point>,w:Int,h:Int,g:ByteArray,dil:ByteArray):QuadScore?{var p=input;val mx=.06*w;val my=.06*h;if(p.any{it.x < -mx||it.x>w+mx||it.y < -my||it.y>h+my})return null
        var ar=area(p);if(ar<0){p=arrayOf(p[0],p[3],p[2],p[1]);ar=-ar};val af=ar/(w*h);if(af<.10||af>1.2||!convex(p))return null
        val sides=DoubleArray(4);for(i in 0..3){sides[i]=distance(p[i],p[(i+1)%4]);if(sides[i]<.14*min(w,h))return null;if(angle(p[(i+3)%4],p[i],p[(i+1)%4]) !in 48.0..132.0)return null}
        if(max(sides[0],sides[2])/min(sides[0],sides[2])>2.6||max(sides[1],sides[3])/min(sides[1],sides[3])>2.6)return null
        val sup=(0..3).map{sideSupport(dil,w,h,p[it],p[(it+1)%4])};val mean=sup.average();if(sup.minOrNull()!!<.26||mean<.42)return null
        val con=(0..3).map{contrast(g,w,h,p[it],p[(it+1)%4],max(3,(max(w,h)*.018).roundToInt()))}.average()
        var score=mean*(.6+.4*sup.minOrNull()!!)*(.40+.60*sqrt(min(1.0,af)));if(con>10)score*=1.10 else if(con < -14)score*=.90
        return QuadScore(p,score,sup,af)
    }
    private fun fitSide(e:ByteArray,w:Int,h:Int,a:Point,b:Point,rad:Double):FittedLine?{val len=distance(a,b);if(len<1)return null;val dx=(b.x-a.x)/len;val dy=(b.y-a.y)/len;val nang=((Math.toDegrees(atan2(dy,dx))+90)%180+180)%180
        val x0=max(1.0,floor(min(a.x,b.x)-rad)).toInt();val x1=min((w-2).toDouble(),ceil(max(a.x,b.x)+rad)).toInt();val y0=max(1.0,floor(min(a.y,b.y)-rad)).toInt();val y1=min((h-2).toDouble(),ceil(max(a.y,b.y)+rad)).toInt()
        var n=0;var sx=0.0;var sy=0.0;var sxx=0.0;var syy=0.0;var sxy=0.0;val trim=.04*len
        for(y in y0..y1)for(x in x0..x1){val v=u(e[y*w+x]);if(v==0)continue;val px=x-a.x;val py=y-a.y;val along=px*dx+py*dy;val perp=-px*dy+py*dx;if(along<trim||along>len-trim||abs(perp)>rad)continue;var d=abs((v-1)-nang);if(d>90)d=180-d;if(d>20)continue;n++;sx+=x;sy+=y;sxx+=x*x;syy+=y*y;sxy+=x*y}
        if(n<max(8.0,len*.25))return null;val mx=sx/n;val my=sy/n;val cxx=sxx/n-mx*mx;val cyy=syy/n-my*my;val cxy=sxy/n-mx*my;val th=.5*atan2(2*cxy,cxx-cyy);var ux=cos(th);var uy=sin(th);if(ux*dx+uy*dy<0){ux=-ux;uy=-uy};return FittedLine(mx,my,ux,uy)
    }
    private fun intersect(a:FittedLine,b:FittedLine):Point?{val det=a.dx*(-b.dy)-a.dy*(-b.dx);if(abs(det)<.1)return null;val rx=b.px-a.px;val ry=b.py-a.py;val s=(rx*(-b.dy)-ry*(-b.dx))/det;return Point(a.px+a.dx*s,a.py+a.dy*s)}
    private fun refine(e:ByteArray,w:Int,h:Int,quad:Array<Point>):Array<Point>{var p=quad.copyOf();val rad=max(2.5,max(w,h)*.009);val tol=max(3.0,max(w,h)*.03)
        repeat(2){val lines=(0..3).map{fitSide(e,w,h,p[it],p[(it+1)%4],rad)};val out=Array(4){i->val a=lines[(i+3)%4];val b=lines[i];val c=if(a!=null&&b!=null)intersect(a,b)else null;if(c!=null&&distance(c,p[i])<tol)c else p[i]};p=out};return p
    }
    private fun order(input:Array<Point>):Array<Point>{val p=input.sortedBy{it.y};val top=p.take(2).sortedBy{it.x};val bottom=p.drop(2).sortedByDescending{it.x};return arrayOf(top[0],top[1],bottom[0],bottom[1])}
    private fun u(b:Byte)=b.toInt() and 255
}
