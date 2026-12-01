package org.offlineconvert.android;

import android.content.res.AssetManager;
import android.net.Uri;
import android.webkit.*;
import java.io.*;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class LocalSite {
    static final String ORIGIN="https://appassets.androidplatform.net",START=ORIGIN+"/convert/index.html";
    private final EngineStore engine;private final AssetManager assets;private final InputFiles inputs;
    private final Map<String,String> headers=new HashMap<>();
    LocalSite(EngineStore e,AssetManager a,InputFiles files){
        engine=e;assets=a;inputs=files;
        headers.put("Cross-Origin-Opener-Policy","same-origin");headers.put("Cross-Origin-Embedder-Policy","require-corp");
        headers.put("Cache-Control","no-store");
        headers.put("Content-Security-Policy","default-src 'none'; script-src 'self' 'unsafe-eval' blob:; style-src 'self' 'unsafe-inline' blob: data:; img-src 'self' blob: data:; media-src 'self' blob: data:; font-src 'self' blob: data:; connect-src 'self' blob: data:; worker-src 'self' blob:; frame-src 'self' blob: data:; object-src 'none'; base-uri 'none'; form-action 'none'");
    }
    static WebResourceResponse missing(){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
    static String mime(String p){
        if(p.endsWith(".js")||p.endsWith(".mjs"))return "application/javascript";
        if(p.endsWith(".wasm"))return "application/wasm";if(p.endsWith(".html"))return "text/html";
        if(p.endsWith(".json"))return "application/json";if(p.endsWith(".css"))return "text/css";
        if(p.endsWith(".woff2"))return "font/woff2";if(p.endsWith(".svg"))return "image/svg+xml";
        String t=URLConnection.guessContentTypeFromName(p);return t==null?"application/octet-stream":t;
    }
    WebResourceResponse serve(WebResourceRequest r){
        Uri u=r.getUrl();String s=u.getScheme(),p=u.getPath();
        if("data".equals(s)||"blob".equals(s)||"about:blank".equals(u.toString()))return null;
        if(!"GET".equals(r.getMethod())||!"https".equals(s)||!"appassets.androidplatform.net".equals(u.getAuthority())||p==null||p.contains("..")||p.contains("\\")||p.contains("//"))return missing();
        if(p.startsWith("/input/"))return inputs.open(p.substring(7));
        try{
            InputStream body;
            if(p.equals("/android/bridge.js")||p.equals("/android/mobile.css"))body=assets.open(p.substring(1));
            else if(p.startsWith("/convert/")){
                String rel=p.substring(9);if(rel.isEmpty())rel="index.html";
                if(rel.equals("mini-coi.js"))body=new ByteArrayInputStream(new byte[0]);
                else if(rel.equals("index.html")){
                    try(InputStream raw=engine.open(rel);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                        OutputFile.copy(raw,out);String html=out.toString("UTF-8");
                        int i=html.toLowerCase(Locale.ROOT).indexOf("<head>");if(i<0)throw new IOException("head");
                        String mobile="<script src='/android/bridge.js'></script><link rel='stylesheet' href='/android/mobile.css'>";
                        html=html.substring(0,i+6)+mobile+html.substring(i+6);
                        body=new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8));
                    }
                }else body=engine.open(rel);
            }else return missing();
            return new WebResourceResponse(mime(p),p.endsWith(".html")||p.endsWith(".js")||p.endsWith(".css")?"UTF-8":null,200,"OK",headers,body);
        }catch(IOException e){return missing();}
    }
}
