import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.util.*;
import org.jetbrains.skia.*;
import org.jetbrains.skia.paragraph.*;
import org.jetbrains.skia.svg.SVGDOM;
import dev.compixel.platform.internal.SkikoNatives;
import androidx.compose.foundation.text.BasicTextKt;
import androidx.compose.ui.Modifier;
import androidx.compose.ui.graphics.SkiaBackedCanvas_skikoKt;
import androidx.compose.ui.platform.FrameRecomposer;
import androidx.compose.ui.platform.ComposeUiSkikoRuntime_nonAndroidKt;
import androidx.compose.ui.scene.*;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

public class Probe {
 static final String LIB="libskiko-linux-x64.so", MAN="/META-INF/compixel-natives/natives.properties";
 static final int W=480,H=320, BG=0xff0e1620;
 static final String NS="NotoSans", NA="NotoNaskhArabic", ND="NotoSansDevanagari";
  static final String[] FONTS={NS,NA,ND};
 static final String[] FONT_HASH={
 "89c3c497f618fdaa0b2d1e98fef93582f28c71debd2c4a8cdf41f190ced2909d",
 "8c67eaa2f0086872628fc3f7f760386f83c8be5c5e9a1ba3a38891237b2ac7cb",
 "79a470365ccb210fa3c7d8d8ff2e005ef9d983cfd067f735a0caf7e15070ca9f"};
 static final String[] TEXT={
 "Compixel: office affine A\u0301 cafés. Wrap the quick brown fox.",
 "السَّلَامُ عَلَيْكُمْ لا محمد السلام عليكم اختبار النص العربي.",
 "नमस्ते दुनिया क्ष त्र ज्ञ कि हिन्दी मापें और पंक्ति तोड़ें।"};
 static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
 static String sha(Path p)throws Exception{return sha(Files.readAllBytes(p));}
 static void req(boolean cond,String msg){if(!cond)throw new AssertionError(msg);}
 static void sameJar(Class<?> k,Path expected)throws Exception{
  req(Path.of(k.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath().equals(expected),"wrong code source "+k.getName());
 }
 static void assertMapped(Path so, boolean mapped)throws Exception{
  var paths=new TreeSet<String>();
  for(String line:Files.readAllLines(Path.of("/proc/self/maps"))){
   if(!line.contains("/"+LIB))continue;
   int i=line.indexOf('/');paths.add(line.substring(i));
  }
  req(mapped?paths.equals(Set.of(so.toString())):paths.isEmpty(),(mapped?"wrong loaded library: ":"preloaded native: ")+paths);
 }
 static String load(String mode,String expected,String official,Path jar)throws Exception{
  req(mode.equals("official")||mode.equals("candidate"),"mode");
  req(expected.matches("[0-9a-f]{64}")&&official.matches("[0-9a-f]{64}"),"sha format");
  req(mode.equals("official")==expected.equals(official),"candidate cannot be official (or wrong official hash)");
  req(System.getProperty("skiko.library.path")==null,"library.path bypass");
  Class<?> runtime=Class.forName("dev.compixel.runtime.RuntimeInfo",false,Probe.class.getClassLoader());
  sameJar(runtime,jar);
  String path=System.getProperty("skiko.data.path");
  try(var ls=Files.list(Path.of(path))){req(ls.findAny().isEmpty(),"cache not empty");}
  assertMapped(null,false);
  var m=new Properties();
  try(var in=runtime.getResourceAsStream(MAN)){req(in!=null,"manifest missing");m.load(in);}
  req(expected.equals(m.getProperty("linux-x64.sha256")),"pack manifest digest mismatch");
  try(var in=runtime.getResourceAsStream("/"+LIB+".sha256")){
   req(in!=null && expected.equals(new String(in.readAllBytes(),StandardCharsets.US_ASCII).trim()),"Skiko hash resource mismatch");
  }
  long t0=System.nanoTime();SkikoNatives.install();long installed=System.nanoTime();
  var so=Path.of(path).resolve("skiko-linux-x64-"+expected).resolve(LIB).toRealPath();
  req(sha(so).equals(expected),"unpacked digest mismatch");
  assertMapped(null,false);
  sameJar(Surface.class,jar);
  long t=System.nanoTime();
  try(var s=Surface.Companion.makeRasterN32Premul(16,16)){s.getCanvas().clear(0xff884422);}
  long t1=System.nanoTime();
  assertMapped(so,true);
  Files.writeString(Path.of("identity.txt"),"mode="+mode+"\nsha256="+expected+"\nexistsAndMapped=true\n");
  System.err.printf(Locale.ROOT,"load.install.ms=%.3f%nload.firstJni.ms=%.3f%n",(installed-t0)/1e6,(t1-t)/1e6);
  return expected;
 }
 static FontCollection fontCollection(TypefaceFontProvider fp,Path dir)throws Exception{
  var fm=FontMgr.Companion.getDefault();
  for(int i=0;i<FONTS.length;i++){
   var f=dir.resolve(FONTS[i]+"-Regular.ttf");
   req(sha(f).equals(FONT_HASH[i]),"font hash "+f);
   try(var type=fm.makeFromFile(f.toString(),0)){
    req(type!=null,"font load "+f);
    fp.registerTypeface(type,FONTS[i]);
   }
  }
  var fc=new FontCollection();fc.setAssetFontManager(fp);fc.setDefaultFontManager(fm);return fc;
 }
 static String scene(Canvas c)throws Exception{
  ComposeUiSkikoRuntime_nonAndroidKt.registerSkikoComposeImplementation();
  Function0<Unit> idle=()->Unit.INSTANCE;
  var size=androidx.compose.ui.unit.IntSize.class.getMethod("box-impl",long.class).invoke(null,((long)W<<32)|H);
  var make=Arrays.stream(CanvasLayersComposeScene_skikoKt.class.getMethods()).filter(m->m.getName().startsWith("CanvasLayersComposeScene-") && !m.getName().endsWith("$default")).findFirst().orElseThrow();
  var basic=Arrays.stream(BasicTextKt.class.getMethods()).filter(m->m.getName().equals("BasicText-RWo7tUw") && m.getParameterTypes()[0]==String.class && m.getParameterCount()==13).findFirst().orElseThrow();
  sameJar(BasicTextKt.class,runtimeJar);
  var density=androidx.compose.ui.unit.DensityKt.Density(1f,1f);
  var platform=Class.forName("androidx.compose.ui.platform.PlatformContext$Empty").getConstructor().newInstance();
  try(var rc=new FrameRecomposer(kotlinx.coroutines.Dispatchers.getUnconfined(),idle);
      var compose=(ComposeScene)make.invoke(null,rc,density,androidx.compose.ui.unit.LayoutDirection.Ltr,size,platform,idle,idle)){
   var measure=new java.util.concurrent.atomic.AtomicReference<String>();
   final var layer = androidx.compose.ui.graphics.GraphicsLayerModifierKt.graphicsLayer(Modifier.Companion, g -> {
    g.setAlpha(.82f);g.setTranslationX(2);g.setRotationZ(1.5f);g.setClip(true);return Unit.INSTANCE;
   });
   Function1<androidx.compose.ui.text.TextLayoutResult,Unit> report = tr -> { if(tr.getLineCount()>0)measure.set(String.format(Locale.ROOT,"compose.basicText=lines:%d,baseline:%.4f,right:%.4f%n",tr.getLineCount(),tr.getFirstBaseline(),tr.getLineRight(0)));return Unit.INSTANCE; };
   compose.setContent(rc.getCompositionContext(),(composer,flags)->{
    try{
     // Set a concrete BasicText into the unmodified Compose project.
     // Defaults are not used; clip=1, min/max lines 1, no AutoSize or color override.
     basic.invoke(null,"Stock Compose · αβ office",layer,androidx.compose.ui.text.TextStyle.Companion.getDefault(),report,1,true,1,1,null,null,composer,0,0);
    }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    return Unit.INSTANCE;
   });
   c.save();
   c.translate(12,12);
   rc.performFrame(1_000_000_000L);
   compose.measureAndLayout();
   compose.draw(SkiaBackedCanvas_skikoKt.asComposeCanvas(c));
   c.restore();
   req(measure.get()!=null,"Compose BasicText didn't measure");return measure.get();
  }
 }
 static void raster(Canvas c,Paint p,ImageFilter blur,SVGDOM svg){
  c.clear(BG);p.setColor(0xffdbe5eb);c.drawRect(7,7,469,42,p);
  c.save();c.clipRect(new Rect(18,46,245,162));
  c.translate(31,59);
  p.setColor(0xff188b9f);p.setAntiAlias(true);
  c.drawRRect(0,0,172,90,new float[]{8,8,8,8,8,8,8,8},p);
  p.setColor(0xfffa9b32);c.drawCircle(175,40,62,p);
  c.restore();
  c.save();
  try(var layer=new Paint()){
   layer.setAlpha(157);layer.setImageFilter(blur);
   c.saveLayer(new Rect(41,52,393,158),layer);
   p.setColor(0xffc1def2);c.drawRect(57,63,171,137,p);
   p.setColor(0xff662aab);c.drawCircle(168,112,33,p);
   c.restore();
  }
  c.translate(306,50);svg.render(c);c.restore();
  try(var builder=new PathBuilder()){ 
   builder.moveTo(255,147).cubicTo(271,96,318,164,358,143).lineTo(438,149).lineTo(435,155).closePath();
   p.setColor(0xff74e187);try(var path=builder.detach()){c.drawPath(path,p);}
  }
 }
 static final java.util.function.BiConsumer<TextStyle,Float> SET_SIZE=(s,v)->{try{for(Method m:TextStyle.class.getMethods())if(m.getName().equals("setFontSize") && m.getReturnType()==void.class){m.invoke(s,v);return;}}catch(ReflectiveOperationException e){throw new IllegalStateException(e);}throw new IllegalStateException("font size setter");};
 static Paragraph p(FontCollection fonts,ParagraphStyle style,TextStyle textStyle,int k){
   textStyle.setColor(0xffe7f2ff);SET_SIZE.accept(textStyle,18f);textStyle.setFontFamily(FONTS[k]);textStyle.setLocale(new String[]{"en","ar","hi"}[k]);
   style.setMaxLinesCount(10);style.setTextStyle(textStyle);
   try(var b=new ParagraphBuilder(style,fonts)){return b.addText(TEXT[k]).build().layout(220);
  }
 }
 static byte[] pixels(Surface s)throws Exception{
  try(var b=new Bitmap();var i=s.makeImageSnapshot()){
   req(b.allocN32Pixels(W,H,false) && i.readPixels(b),"readPixels");
   byte[] raw=b.readPixels(b.getImageInfo(),W*4,0,0);
   req(raw!=null && raw.length==W*H*4,"unexpected raster length");
   req(b.getColor(2,2)==BG,"unaffected pixel");
   req(b.getColor(24,158)==BG,"clip leaked");
   req(b.getColor(109,93)!=BG && b.getColor(324,71)!=BG,"raster or SVG blank");
   return raw;
  }
 }
 static void metrics(StringBuilder out,Paragraph p,int k){
  req( p.getLineNumber()>=2 && p.getHeight()>20,"paragraph wrapping "+k+" text="+p.getText()+" lines="+p.getLineNumber()+" height="+p.getHeight()+" longest="+p.getLongestLine()+" unresolved="+p.getUnresolvedGlyphsCount());
  req(p.getUnresolvedGlyphsCount()==0,"missing glyphs "+FONTS[k]);
  var box=p.getRectsForRange(0,3,RectHeightMode.TIGHT,RectWidthMode.TIGHT);
  req(box.length>0,"selection bounds");
  var b=box[0].getRect();var pos=p.getGlyphPositionAtCoordinate(41,12);
  var word=p.getWordBoundary(3);
  out.append(String.format(Locale.ROOT,"paragraph[%s]=lines:%d,h:%.4f,long:%.4f,select:%.4f/%.4f/%.4f/%.4f,hit:%d,word:%d/%d%n",FONTS[k],p.getLineNumber(),p.getHeight(),p.getLongestLine(),b.getLeft(),b.getTop(),b.getRight(),b.getBottom(),pos.getPosition(),word.getStart(),word.getEnd()));
 }
 static Path runtimeJar;
 public static void main(String[] args)throws Exception{
  String mode=args[0],expected=args[1],official=args[2];Path fonts=Path.of(args[3]);runtimeJar=Path.of(args[4]);
  load(mode,expected,official,runtimeJar);
  StringBuilder out=new StringBuilder();
  try(var surface=Surface.Companion.makeRasterN32Premul(W,H);var fp=new TypefaceFontProvider();var fc=fontCollection(fp,fonts);
      var st=new ParagraphStyle();var tx=new TextStyle();var paint=new Paint();
      var blur=ImageFilter.Companion.makeBlur(3,3,FilterTileMode.CLAMP,null,null);
      var doc=Data.Companion.makeFromBytes(XML,0,XML.length);var svg=new SVGDOM(doc)){
   var c=surface.getCanvas();svg.setContainerSize(112,98);
   raster(c,paint,blur,svg);
   for(int k=0;k<3;k++)try(var p=p(fc,st,tx,k)){metrics(out,p,k);p.paint(c,(k==2?250:18),(k==1?248:169));}
   byte[] before=pixels(surface);
   out.append(scene(c));
   byte[] finalPixels=pixels(surface);
   req(!Arrays.equals(before,finalPixels),"Compose render did not change any pixels");
   Files.write(Path.of("frame.bgra"),finalPixels);
   out.append("frame.sha256="+sha(finalPixels)+"\n");
   try(var img=surface.makeImageSnapshot(); var png=img.encodeToData(EncodedImageFormat.PNG,100,0)){
    req(png!=null,"PNG encode");
    byte[] data=png.getBytes();
    Files.write(Path.of("frame.png"),data);
    try(var decoded=Image.Companion.makeFromEncoded(data);var b=new Bitmap()){
     req(decoded.getWidth()==W && decoded.getHeight()==H && b.allocN32Pixels(W,H,false) && decoded.readPixels(b),"PNG decode");
     req(Arrays.equals(finalPixels,b.readPixels(b.getImageInfo(),W*4,0,0)),"PNG roundtrip changed pixels");
    }
   }
   System.out.print(out);
   Files.writeString(Path.of("deterministic.txt"),out);
   bench(c,paint,blur,svg,fc,st,tx);
  }
 }
 static void bench(Canvas c,Paint p,ImageFilter blur,SVGDOM svg,FontCollection fc,ParagraphStyle st,TextStyle tx){
  var t=new long[180];
  for(int i=0;i<t.length;i++){
   long start=System.nanoTime();
   raster(c,p,blur,svg);
   for(int k=0;k<3;k++)try(var para=p(fc,st,tx,k)){para.paint(c,(k==2?250:18),(k==1?248:169));}
   t[i]=System.nanoTime()-start;
  }
  Arrays.sort(t,60,t.length);
  System.err.printf(Locale.ROOT,"kernel.n=120 warmup=60 p50.ms=%.4f p95.ms=%.4f%n",(t[119]+t[120])/2e6,t[173]/1e6);
 }
 static final byte[] XML=("<svg xmlns='http://www.w3.org/2000/svg' width='112' height='98' viewBox='0 0 112 98'><defs><linearGradient id='g'><stop stop-color='#f6c271'/><stop offset='1' stop-color='#c64f44'/></linearGradient></defs><g fill='url(#g)' transform='translate(2,1)'><rect x='3' y='3' width='64' height='56' rx='6'/><path d='M33 21 L106 7 L92 84 Z'/></g></svg>").getBytes(StandardCharsets.UTF_8);
}
