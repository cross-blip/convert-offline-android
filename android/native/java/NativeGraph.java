package org.offlineconvert.android;

import java.util.*;

/** Shortest usable route over the installed readers, writers and typed intermediate files. */
final class NativeGraph {
    private NativeGraph() {}

    private static final class Node {
        final String name, mime;
        final List<NativeFormat> steps;
        final boolean silent;
        Node(String name, String mime, List<NativeFormat> steps, boolean silent) {
            this.name=name; this.mime=mime; this.steps=steps; this.silent=silent;
        }
    }

    // Each bridge has an actual producer. Restrict lossy or wrapper intermediates
    // to destinations for which their contents can still be meaningfully converted.
    private static List<NativeFormat> bridges(String ext) {
        if (NativeRoutes.modelInput(ext)) return Collections.singletonList(NativeFormat.PNG);
        if (Arrays.asList("db","sqlite","sqlite3","itdb").contains(ext)) return Collections.singletonList(NativeFormat.DATA_CSV);
        if (ext.equals("lang")) return Collections.singletonList(NativeFormat.DATA_JSON);
        if (ext.equals("csv")) return Collections.singletonList(NativeFormat.PANDOC_HTML5);
        if (ext.equals("json")) return Collections.singletonList(NativeFormat.UTF8);
        if (ext.equals("svg") || ext.equals("pdf")) return Collections.singletonList(NativeFormat.DOCUMENT_PNG);
        if (NativeRoutes.reader(ext)!=null && !ext.equals("html")) return Collections.singletonList(NativeFormat.DOCUMENT_PDF);
        return Collections.emptyList();
    }

    private static boolean useful(NativeFormat target, NativeFormat bridge) {
        if (bridge == NativeFormat.DATA_CSV || bridge == NativeFormat.PANDOC_HTML5)
            return target.document || "pandoc".equals(target.engine) || "page-image".equals(target.engine);
        if (bridge == NativeFormat.DATA_JSON || bridge == NativeFormat.UTF8)
            return "text".equals(target.engine) || target == NativeFormat.DATA_HTML;
        if (bridge == NativeFormat.DOCUMENT_PDF)
            return target.document || "page-image".equals(target.engine);
        return "magick".equals(target.engine) || target.image() || target == NativeFormat.DATA_HTML;
    }

    static boolean imageInput(String name, String mime) {
        return mime.startsWith("image/") ||
            NativeFormat.directFormats(name, "").contains(NativeFormat.PNG);
    }

    static boolean silentOutput(boolean silentInput, NativeFormat target) {
        return target.mime.startsWith("image/") || target == NativeFormat.HEVC || "stream-video".equals(target.engine) ||
            (silentInput && target.video() && SiteMedia.encodesStreams(target));
    }

    static boolean supportsStreams(boolean silentInput, NativeFormat target) {
        return !silentInput || !SiteMedia.requiresAudio(target);
    }

    static Map<NativeFormat,List<NativeFormat>> paths(String name, String mime) {
        return paths(name,mime,null,Collections.emptySet());
    }

    static String edge(String input,NativeFormat output){return (input==null?"":input)+"\n"+output.name();}

    static String family(NativeFormat format){
        if(NativeSite.isSite(format))return NativeSite.id(format);
        if(format==NativeFormat.PANDOC_CSLJSON)return "csljson";
        if(format==NativeFormat.ORIGINAL_JPEG)return "original-jpeg";
        if(format==NativeFormat.UNPACK)return "ANY";
        String ext=format.extension;
        return ext.equals("jpg")?"jpeg":ext.equals("yml")?"yaml":ext;
    }

    static NativeFormat preferred(String input, String family) {
        String extension=NativeFormat.extensionOf(input);
        if(extension.equals("csv") && family.equals("json"))return NativeFormat.SITE_TOJSON_JSON;
        if(extension.equals("pptx") && family.equals("pdf"))return NativeFormat.SITE_PPTXRENDERER_PDF;
        if((extension.equals("html")||extension.equals("htm")) && family.equals("svg"))return NativeFormat.SITE_HTMLTOSVG_SVG;
        if(NativeRoutes.modelInput(extension) && family.equals("png"))return NativeFormat.SITE_THREEJS_PNG;
        return null;
    }

    static List<NativeFormat> simpleFormats(String input, Map<NativeFormat,List<NativeFormat>> paths) {
        Map<String,NativeFormat> choices = new LinkedHashMap<>();
        for (Map.Entry<NativeFormat,List<NativeFormat>> entry : paths.entrySet()) {
            NativeFormat candidate=entry.getKey();
            String family=family(candidate);
            NativeFormat current=choices.get(family), recommended=preferred(input,family);
            if (current==null || candidate==recommended ||
                    (current!=recommended && entry.getValue().size()<paths.get(current).size())) {
                choices.put(family,candidate);
            }
        }
        return new ArrayList<>(choices.values());
    }

    static Map<NativeFormat,List<NativeFormat>> paths(String name, String mime,String initialId,Set<String> rejected) {
        Map<NativeFormat,List<NativeFormat>> paths=new LinkedHashMap<>();
        Set<String> visited=new HashSet<>();
        Set<String> enqueued=new HashSet<>();
        ArrayDeque<Node> queue=new ArrayDeque<>();
        queue.add(new Node(name, mime, Collections.emptyList(), imageInput(name, mime)));
        while (!queue.isEmpty()) {
            Node node=queue.remove();
            String ext=NativeFormat.extensionOf(node.name);
            NativeFormat prior=node.steps.isEmpty()?null:node.steps.get(node.steps.size()-1);
            String id=prior==null?initialId:NativeSite.isSite(prior)?NativeSite.id(prior):null;
            String state=ext+"|"+(id==null?"":id)+"|"+node.silent;
            if(prior!=null && !rejected.isEmpty())state+="|"+prior.name();
            if (!visited.add(state)) continue;
            List<NativeFormat> choices=prior==null&&initialId!=null?NativeSite.choices(node.name,node.mime,id):NativeFormat.available(node.name,node.mime,id);
            List<NativeFormat> intermediates=bridges(ext);
            for (NativeFormat end : choices) {
                if (end == NativeFormat.ORIGINAL_JPEG && prior != null) continue;
                if (!supportsStreams(node.silent, end)) continue;
                if(!rejected.isEmpty() && rejected.contains(edge(prior==null?"":prior.name(),end)))continue;
                if (prior!=null) {
                    if (NativeSite.isSite(end) && id!=null && !NativeSite.matches(end,id) && !NativeSite.wildcardWriter(end)) continue;
                    if (!NativeSite.isSite(prior) && !NativeSite.isSite(end) && !useful(end,prior)) continue;
                }
                if (prior != null && node.steps.contains(end)) continue;
                List<NativeFormat> route=new ArrayList<>(node.steps);
                route.add(end);
                paths.putIfAbsent(end,route);
                boolean siteBridge=NativeSite.isSite(end) && !end.pages && !NativeSite.id(end).equals("ANY")
                    && !NativeSite.wildcardWriter(end);
                boolean silent = silentOutput(node.silent, end);
                if ((intermediates.contains(end) || siteBridge) && enqueued.add(end.name() + "|" + silent))
                    queue.add(new Node("intermediate."+end.extension,end.mime,route,silent));
            }
        }
        if(rejected.isEmpty()){
            NativeFormat extractor=null;
            for(Map.Entry<NativeFormat,List<NativeFormat>> entry:paths.entrySet()){
                if(entry.getValue().size()==1 && "ANY".equals(family(entry.getKey()))){extractor=entry.getKey();break;}
            }
            if(extractor!=null)for(NativeFormat target:NativeFormat.values()){
                if(NativeSite.isSite(target)&&!paths.containsKey(target))paths.put(target,Arrays.asList(extractor,target));
            }
        }
        return paths;
    }

    static boolean multiple(List<NativeFormat> path) {
        if (path!=null) for (NativeFormat step:path) if (step.pages) return true;
        return false;
    }
}
