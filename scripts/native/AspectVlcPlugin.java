package __PKG__;

import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.WebView;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.ArrayList;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

/**
 * Player nativo com o motor do VLC: pula em qualquer arquivo (inclusive MKV sem indice) e mostra
 * as faixas de audio e de legenda. Fala a mesma lingua do AspectPlayerPlugin (mesmos metodos e eventos),
 * entao o resto do app nao muda. O video aparece atras da WebView (transparente).
 */
@CapacitorPlugin(name = "AspectVlc")
public class AspectVlcPlugin extends Plugin {
    private LibVLC lib;
    private MediaPlayer mp;
    private VLCVideoLayout layout;
    private String state = "buffering";
    private boolean spuInit = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (mp == null) return;
            emitState();
            if (!"ended".equals(state)) handler.postDelayed(this, 500);
        }
    };

    private final Runnable tracksTask = new Runnable() {
        @Override
        public void run() {
            emitTracks();
        }
    };

    private void ui(Runnable r) {
        getActivity().runOnUiThread(r);
    }

    private void dbg(final String msg) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                JSObject o = new JSObject();
                o.put("msg", msg);
                notifyListeners("exoDebug", o);
            }
        });
    }

    private final MediaPlayer.EventListener listener = new MediaPlayer.EventListener() {
        @Override
        public void onEvent(MediaPlayer.Event ev) {
            if (mp == null) return;
            switch (ev.type) {
                case MediaPlayer.Event.Playing:
                    state = "ready";
                    handler.removeCallbacks(tracksTask);
                    handler.postDelayed(tracksTask, 800);
                    break;
                case MediaPlayer.Event.Paused:
                    state = "ready";
                    break;
                case MediaPlayer.Event.Buffering:
                    state = ev.getBuffering() >= 100f ? "ready" : "buffering";
                    break;
                case MediaPlayer.Event.EndReached:
                    state = "ended";
                    break;
                case MediaPlayer.Event.EncounteredError:
                    emitError();
                    return;
                case MediaPlayer.Event.ESAdded:
                case MediaPlayer.Event.ESSelected:
                    handler.removeCallbacks(tracksTask);
                    handler.postDelayed(tracksTask, 400);
                    return;
                case MediaPlayer.Event.SeekableChanged:
                    dbg("VLC seekable=" + ev.getSeekable());
                    break;
                default:
                    return;
            }
            emitState();
        }
    };

    private void emitError() {
        JSObject o = new JSObject();
        o.put("code", 0);
        o.put("message", "O VLC não conseguiu reproduzir este vídeo");
        notifyListeners("exoError", o);
    }

    private void emitState() {
        if (mp == null) return;
        long t = mp.getTime();
        if (t < 0) t = 0;
        long d = mp.getLength();
        if (d < 0) d = 0;
        JSObject o = new JSObject();
        o.put("state", state);
        o.put("playing", mp.isPlaying());
        o.put("seekable", mp.isSeekable());
        o.put("position", "ended".equals(state) && d > 0 ? d : t);
        o.put("duration", d);
        notifyListeners("exoState", o);
    }

    private String langCode(String s) {
        String x = s.toLowerCase();
        if (x.contains("portugu")) return "pt";
        if (x.contains("ingl") || x.contains("english")) return "en";
        if (x.contains("espa") || x.contains("spanish")) return "es";
        if (x.contains("franc") || x.contains("french")) return "fr";
        if (x.contains("ital")) return "it";
        if (x.contains("alem") || x.contains("german") || x.contains("deutsch")) return "de";
        if (x.contains("japon") || x.contains("japanese")) return "ja";
        if (x.contains("corean") || x.contains("korean")) return "ko";
        if (x.contains("russ")) return "ru";
        if (x.contains("chin")) return "zh";
        return x.length() <= 3 ? x : s;
    }

    private JSObject trackObj(MediaPlayer.TrackDescription t, boolean sel) {
        String name = t.name == null ? "" : t.name;
        String lang = "";
        String label = name;
        int b = name.lastIndexOf('[');
        if (b >= 0 && name.endsWith("]")) {
            lang = langCode(name.substring(b + 1, name.length() - 1).trim());
            label = name.substring(0, b).trim();
            if (label.endsWith("-")) label = label.substring(0, label.length() - 1).trim();
        }
        JSObject o = new JSObject();
        o.put("id", String.valueOf(t.id));
        o.put("lang", lang);
        o.put("label", label);
        o.put("desc", "");
        o.put("sel", sel);
        return o;
    }

    private void emitTracks() {
        if (mp == null) return;
        try {
            // o app escolhe a legenda: comeca sem nenhuma
            if (!spuInit) {
                spuInit = true;
                mp.setSpuTrack(-1);
            }
            JSArray audio = new JSArray();
            JSArray text = new JSArray();
            MediaPlayer.TrackDescription[] at = mp.getAudioTracks();
            int ca = mp.getAudioTrack();
            if (at != null) {
                for (MediaPlayer.TrackDescription t : at) {
                    if (t.id < 0) continue;
                    audio.put(trackObj(t, t.id == ca));
                }
            }
            MediaPlayer.TrackDescription[] st = mp.getSpuTracks();
            int cs = mp.getSpuTrack();
            if (st != null) {
                for (MediaPlayer.TrackDescription t : st) {
                    if (t.id < 0) continue;
                    text.put(trackObj(t, t.id == cs));
                }
            }
            JSObject o = new JSObject();
            o.put("audio", audio);
            o.put("text", text);
            notifyListeners("exoTracks", o);
        } catch (Throwable e) {
            dbg("faixas: " + e);
        }
    }

    private void release() {
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(tracksTask);
        if (mp != null) {
            try {
                mp.setEventListener(null);
                mp.stop();
                mp.detachViews();
                mp.release();
            } catch (Throwable e) {
            }
            mp = null;
        }
        if (layout != null) {
            ViewGroup p = (ViewGroup) layout.getParent();
            if (p != null) p.removeView(layout);
            layout = null;
        }
        spuInit = false;
        state = "buffering";
    }

    @PluginMethod
    public void open(final PluginCall call) {
        final String url = call.getString("url");
        final long pos = call.getData().optLong("position", 0L);
        final float rate = (float) call.getData().optDouble("rate", 1.0);
        ui(new Runnable() {
            @Override
            public void run() {
                try {
                    release();
                    if (lib == null) {
                        ArrayList<String> args = new ArrayList<String>();
                        args.add("--network-caching=3000");
                        args.add("--file-caching=3000");
                        args.add("--live-caching=3000");
                        args.add("--http-reconnect");
                        lib = new LibVLC(getContext(), args);
                    }
                    String ua = null;
                    try {
                        ua = getBridge().getWebView().getSettings().getUserAgentString();
                    } catch (Exception ignored) {
                    }
                    if (ua == null || ua.length() < 10) ua = "Mozilla/5.0 (Linux; Android) Aspect";

                    mp = new MediaPlayer(lib);
                    layout = new VLCVideoLayout(getContext());
                    layout.setBackgroundColor(Color.BLACK);
                    layout.setFocusable(false);
                    layout.setFocusableInTouchMode(false);
                    mp.attachViews(layout, null, true, false);

                    WebView wv = getBridge().getWebView();
                    ViewGroup parent = (ViewGroup) wv.getParent();
                    parent.addView(layout, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    wv.setBackgroundColor(Color.TRANSPARENT);
                    wv.requestFocus();

                    Media media = new Media(lib, Uri.parse(url));
                    media.addOption(":http-user-agent=" + ua);
                    if (pos > 0) media.addOption(":start-time=" + (pos / 1000.0));
                    mp.setMedia(media);
                    media.release();
                    mp.setEventListener(listener);
                    mp.setRate(rate);
                    state = "buffering";
                    mp.play();
                    handler.removeCallbacks(ticker);
                    handler.post(ticker);
                    dbg("VLC aberto: pos=" + pos + " ms");
                    call.resolve();
                } catch (Throwable e) {
                    release();
                    call.reject(String.valueOf(e.getMessage()));
                }
            }
        });
    }

    @PluginMethod
    public void play(final PluginCall call) {
        ui(new Runnable() {
            @Override
            public void run() {
                if (mp != null) mp.play();
                call.resolve();
            }
        });
    }

    @PluginMethod
    public void pause(final PluginCall call) {
        ui(new Runnable() {
            @Override
            public void run() {
                if (mp != null) mp.pause();
                call.resolve();
            }
        });
    }

    @PluginMethod
    public void seek(final PluginCall call) {
        final long pos = call.getData().optLong("position", 0L);
        ui(new Runnable() {
            @Override
            public void run() {
                if (mp != null) {
                    dbg("VLC pulo para " + pos + " ms (seekable=" + mp.isSeekable() + ")");
                    mp.setTime(pos);
                    emitState();
                }
                call.resolve();
            }
        });
    }

    @PluginMethod
    public void rate(final PluginCall call) {
        final float r = (float) call.getData().optDouble("rate", 1.0);
        ui(new Runnable() {
            @Override
            public void run() {
                if (mp != null) mp.setRate(r);
                call.resolve();
            }
        });
    }

    @PluginMethod
    public void selectAudio(final PluginCall call) {
        final String id = call.getString("id");
        ui(new Runnable() {
            @Override
            public void run() {
                try {
                    if (mp != null && id != null) mp.setAudioTrack(Integer.parseInt(id));
                } catch (Exception e) {
                }
                handler.removeCallbacks(tracksTask);
                handler.postDelayed(tracksTask, 300);
                call.resolve();
            }
        });
    }

    @PluginMethod
    public void selectText(final PluginCall call) {
        final String id = call.getString("id");
        ui(new Runnable() {
            @Override
            public void run() {
                try {
                    if (mp != null) mp.setSpuTrack(id == null || "off".equals(id) ? -1 : Integer.parseInt(id));
                } catch (Exception e) {
                }
                handler.removeCallbacks(tracksTask);
                handler.postDelayed(tracksTask, 300);
                call.resolve();
            }
        });
    }

    @PluginMethod
    public void close(final PluginCall call) {
        ui(new Runnable() {
            @Override
            public void run() {
                release();
                call.resolve();
            }
        });
    }

    @Override
    protected void handleOnPause() {
        if (mp != null) mp.pause();
    }

    @Override
    protected void handleOnDestroy() {
        release();
        if (lib != null) {
            try {
                lib.release();
            } catch (Throwable e) {
            }
            lib = null;
        }
        super.handleOnDestroy();
    }
}
