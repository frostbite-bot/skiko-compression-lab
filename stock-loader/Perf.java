import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import androidx.compose.foundation.text.BasicTextKt;
import androidx.compose.runtime.MutableState;
import androidx.compose.runtime.SnapshotStateKt;
import androidx.compose.runtime.snapshots.Snapshot;
import androidx.compose.ui.Modifier;
import androidx.compose.ui.graphics.SkiaBackedCanvas_skikoKt;
import androidx.compose.ui.platform.ComposeUiSkikoRuntime_nonAndroidKt;
import androidx.compose.ui.platform.FrameRecomposer;
import androidx.compose.ui.scene.CanvasLayersComposeScene_skikoKt;
import androidx.compose.ui.scene.ComposeScene;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import org.jetbrains.skia.*;
import org.jetbrains.skia.paragraph.*;
import org.jetbrains.skia.svg.SVGDOM;

public final class Perf {
    static volatile int sink;
    static final String[] TITLES = {"Storage terminal · office", "Pump settings · alpha β", "Search the inventory", "Network tools · Affine"};
    static class Scene implements AutoCloseable {
        final FrameRecomposer recomposer;
        final ComposeScene compose;
        final MutableState<String> label = SnapshotStateKt.mutableStateOf(TITLES[0], SnapshotStateKt.structuralEqualityPolicy());
        final AtomicInteger layouts = new AtomicInteger();
        int frame;
        Scene() throws Exception {
            ComposeUiSkikoRuntime_nonAndroidKt.registerSkikoComposeImplementation();
            Function0<Unit> idle = () -> Unit.INSTANCE;
            var sz = androidx.compose.ui.unit.IntSize.class.getMethod("box-impl", long.class)
                    .invoke(null, ((long) Probe.W << 32) | Probe.H);
            Method make = Arrays.stream(CanvasLayersComposeScene_skikoKt.class.getMethods())
                    .filter(m -> m.getName().startsWith("CanvasLayersComposeScene-") && !m.getName().endsWith("$default")).findFirst().orElseThrow();
            Method basic = Arrays.stream(BasicTextKt.class.getMethods()).filter(m -> m.getName().equals("BasicText-RWo7tUw")
                    && m.getParameterTypes()[0] == String.class && m.getParameterCount() == 13).findFirst().orElseThrow();
            Probe.sameJar(BasicTextKt.class, Probe.runtimeJar);
            recomposer = new FrameRecomposer(kotlinx.coroutines.Dispatchers.getUnconfined(), idle);
            var platform = Class.forName("androidx.compose.ui.platform.PlatformContext$Empty").getConstructor().newInstance();
            compose = (ComposeScene) make.invoke(null, recomposer, androidx.compose.ui.unit.DensityKt.Density(1f, 1f),
                    androidx.compose.ui.unit.LayoutDirection.Ltr, sz, platform, idle, idle);
            var layer = androidx.compose.ui.graphics.GraphicsLayerModifierKt.graphicsLayer(Modifier.Companion, g -> {
                g.setAlpha(.82f); g.setTranslationX(2); g.setRotationZ(1.5f); g.setClip(true); return Unit.INSTANCE;
            });
            Function1<androidx.compose.ui.text.TextLayoutResult, Unit> report = t -> {
                if (t.getLineCount() > 0) layouts.incrementAndGet();
                return Unit.INSTANCE;
            };
            compose.setContent(recomposer.getCompositionContext(), (composer, flags) -> {
                try {
                    basic.invoke(null, label.getValue(), layer, androidx.compose.ui.text.TextStyle.Companion.getDefault(),
                          report, 1, true, 1, 1, null, null, composer, 0, 0);
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                return Unit.INSTANCE;
            });
        }
        void draw(Canvas c) {
            frame++;
            label.setValue(TITLES[frame % TITLES.length]);
            Snapshot.Companion.sendApplyNotifications();
            recomposer.performFrame(1_000_000_000L + frame * 16_666_667L);
            compose.measureAndLayout();
            c.clear(Probe.BG);
            compose.draw(SkiaBackedCanvas_skikoKt.asComposeCanvas(c));
        }
        public void close() { compose.close(); recomposer.close(); }
    }
    static String frame(Surface surface) throws Exception {
        try(var img=surface.makeImageSnapshot(); var b=new Bitmap()) {
            Probe.req(b.allocN32Pixels(Probe.W, Probe.H, false) && img.readPixels(b), "frame readback");
            var p=b.readPixels(b.getImageInfo(), Probe.W * 4, 0, 0);
            Probe.req(p != null && p.length == Probe.W * Probe.H * 4, "frame byte length");
            return Probe.sha(p);
        }
    }
    static void timed(StringBuilder csv, String mode, int count, int warm, int samples, Runnable fn) {
        for (int i=0; i<warm+samples; i++) {
            long start = System.nanoTime();
            for (int k=0; k<count; k++) fn.run();
            long delta = System.nanoTime()-start;
            if (i>=warm) csv.append(mode).append(',').append(delta).append('\n');
        }
    }
    public static void main(String[] args) throws Exception {
        Probe.runtimeJar = Path.of(args[4]);
        Probe.load(args[0], args[1], args[2], Probe.runtimeJar);
        long[] timers = new long[4000];
        for (int i=0; i<timers.length; i++) { long t=System.nanoTime(); timers[i]=System.nanoTime()-t; }
        Arrays.sort(timers);
        StringBuilder csv = new StringBuilder("workload,ns\n");
        StringBuilder results = new StringBuilder();
        try(var s=Surface.Companion.makeRasterN32Premul(Probe.W,Probe.H);
            var provider=new TypefaceFontProvider(); var fonts=Probe.fontCollection(provider,Path.of(args[3]));
            var style=new ParagraphStyle(); var text=new TextStyle(); var paint=new Paint();
            var blur=ImageFilter.Companion.makeBlur(3,3,FilterTileMode.CLAMP,null,null);
            var doc=Data.Companion.makeFromBytes(Probe.XML,0,Probe.XML.length); var svg=new SVGDOM(doc)) {
            final Canvas c=s.getCanvas();
            svg.setContainerSize(112,98);
            timed(csv,"shape_layout",32,360,600,()->{
                int value=1;
                for(int k=0;k<3;k++) try(var p=Probe.p(fonts,style,text,k)) {
                    value=31*value+p.getLineNumber();
                    value=31*value+Float.floatToIntBits(p.getLongestLine());
                }
                sink=value;
            });
            results.append("shape.minibatch.check=").append(sink).append('\n');
            timed(csv,"canvas_paint",4,90,180,()->{
                // Preserve the starter transform outside the drawing fixture.
                int save=c.save();
                Probe.raster(c,paint,blur,svg);
                c.restoreToCount(save);
            });
            results.append("canvas.frame=").append(frame(s)).append('\n');
            try(var scene=new Scene()) {
                timed(csv,"compose_update_layout_draw",4,360,600,()->scene.draw(c));
                Probe.req(scene.layouts.get() >= (360+600)*4,"Compose did not continue to remeasure the changing title: "+scene.layouts.get());
                results.append("compose.layouts=").append(scene.layouts.get()).append('\n');
                results.append("compose.frame=").append(frame(s)).append('\n');
            }
        }
        Files.writeString(Path.of("samples.csv"), csv);
        Files.writeString(Path.of("verified.txt"), results);
        Files.writeString(Path.of("timer-ns.txt"), Long.toString(timers[timers.length*99/100]));
    }
}
