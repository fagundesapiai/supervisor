package br.partituras.leitor;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.json.JSONObject;

/** Mostra o leitor (assets/index.html) e entrega a ele os PDFs abertos por outros aplicativos. */
public class Principal extends Activity {
    private static final String SITE = "https://appassets.androidplatform.net/";
    private static final int ESCOLHER = 1;

    private WebView web;
    private boolean lendo;
    private ValueCallback<Uri[]> escolha;
    private final List<Uri> recebidos = new ArrayList<Uri>();
    private final ArrayDeque<Integer> fila = new ArrayDeque<Integer>();

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Ponte(), "App");
        web.setWebViewClient(new Paginas());
        web.setWebChromeClient(new Escolhedor());
        if (estado == null) guardar(getIntent());
        web.loadUrl(SITE + "index.html");
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        guardar(i);
        web.evaluateJavascript("window.receber&&receber()", null);
    }

    private void guardar(Intent i) {
        // Reabrir pela lista de recentes repete o intent antigo: ignora.
        if (i == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        String acao = i.getAction();
        if (Intent.ACTION_VIEW.equals(acao)) {
            por(i.getData());
        } else if (Intent.ACTION_SEND.equals(acao)) {
            Parcelable p = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (p instanceof Uri) por((Uri) p);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(acao)) {
            ArrayList<Parcelable> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) for (Parcelable p : l) if (p instanceof Uri) por((Uri) p);
        }
    }

    private void por(Uri u) {
        if (u == null) return;
        synchronized (recebidos) {
            recebidos.add(u);
            fila.add(recebidos.size() - 1);
        }
    }

    private String nome(Uri u) {
        String n = null;
        try {
            Cursor c = getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) n = c.getString(0);
                } finally {
                    c.close();
                }
            }
        } catch (Exception e) {
            // alguns aplicativos não informam o nome
        }
        if (n == null) n = u.getLastPathSegment();
        if (n == null) return "Partitura.pdf";
        return n.substring(n.lastIndexOf('/') + 1);
    }

    /** Chamado pelo index.html, fora da thread da tela. */
    private class Ponte {
        @JavascriptInterface
        public String proximo() {
            Integer n;
            Uri u;
            synchronized (recebidos) {
                n = fila.poll();
                if (n == null) return "";
                u = recebidos.get(n);
            }
            try {
                return new JSONObject().put("url", SITE + "recebido/" + n).put("nome", nome(u)).toString();
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void leitura(final boolean sim) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    lendo = sim;
                    if (sim) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    setRequestedOrientation(sim ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                    telaCheia();
                }
            });
        }
    }

    private void telaCheia() {
        getWindow().getDecorView().setSystemUiVisibility(lendo
                ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                : View.SYSTEM_UI_FLAG_VISIBLE);
    }

    @Override
    public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (foco && lendo) telaCheia();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("!!(window.voltar&&voltar())", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String r) {
                if (!"true".equals(r)) finish();
            }
        });
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    /** Serve os arquivos do aplicativo e os PDFs recebidos; nada vai para a internet. */
    private class Paginas extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String url = r.getUrl().toString();
            if (url.startsWith(SITE)) {
                String p = r.getUrl().getPath().substring(1);
                try {
                    if (p.startsWith("recebido/")) {
                        Uri u;
                        synchronized (recebidos) {
                            u = recebidos.get(Integer.parseInt(p.substring(9)));
                        }
                        InputStream in = getContentResolver().openInputStream(u);
                        if (in != null) return new WebResourceResponse("application/pdf", null, in);
                    } else {
                        return new WebResourceResponse(p.endsWith(".js") ? "text/javascript" : "text/html",
                                "utf-8", getAssets().open(p));
                    }
                } catch (Exception e) {
                    // cai no 404 abaixo
                }
            }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<String, String>(),
                    new ByteArrayInputStream(new byte[0]));
        }

        // sem @Override: o método surgiu na API 24 e compilamos com a 23
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return !r.getUrl().toString().startsWith(SITE);
        }
    }

    private class Escolhedor extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> retorno, FileChooserParams p) {
            if (escolha != null) escolha.onReceiveValue(null);
            escolha = retorno;
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/pdf")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), ESCOLHER);
                return true;
            } catch (Exception e) {
                escolha = null;
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int pedido, int resultado, Intent d) {
        super.onActivityResult(pedido, resultado, d);
        if (pedido != ESCOLHER || escolha == null) return;
        Uri[] us = null;
        if (resultado == RESULT_OK && d != null) {
            ClipData c = d.getClipData();
            if (c != null) {
                us = new Uri[c.getItemCount()];
                for (int i = 0; i < us.length; i++) us[i] = c.getItemAt(i).getUri();
            } else if (d.getData() != null) {
                us = new Uri[] {d.getData()};
            }
        }
        escolha.onReceiveValue(us);
        escolha = null;
    }
}
