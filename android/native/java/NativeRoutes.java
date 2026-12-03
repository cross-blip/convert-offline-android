package org.offlineconvert.android;

import java.util.Locale;

final class NativeRoutes {
    private NativeRoutes() {}

    static String readers(String extension) {
        switch (extension) {
            case "1": return "man";
            case "adoc": return "asciidoc";
            case "bib": return "biblatex bibtex";
            case "bits": return "bits";
            case "creole": return "creole";
            case "csv": return "csv";
            case "dj": return "djot";
            case "docx": return "docx";
            case "dokuwiki": return "dokuwiki";
            case "endnotexml": return "endnotexml";
            case "epub": return "epub";
            case "fb2": return "fb2";
            case "haddock": return "haddock";
            case "htm": return "html";
            case "html": return "html";
            case "ipynb": return "ipynb";
            case "jira": return "jira";
            case "json": return "csljson json";
            case "markdown": return "markdown";
            case "md": return "markdown gfm commonmark commonmark_x markdown_github markdown_mmd markdown_phpextra markdown_strict";
            case "mdoc": return "mdoc";
            case "muse": return "muse";
            case "odt": return "odt";
            case "opml": return "opml";
            case "org": return "org";
            case "pod": return "pod";
            case "pptx": return "pptx";
            case "ris": return "ris";
            case "rst": return "rst";
            case "rtf": return "rtf";
            case "t2t": return "t2t";
            case "tex": return "latex";
            case "textile": return "textile";
            case "tikiwiki": return "tikiwiki";
            case "tsv": return "tsv";
            case "twiki": return "twiki";
            case "txt": return "markdown";
            case "typ": return "typst";
            case "vimwiki": return "vimwiki";
            case "wiki": return "mediawiki";
            case "xhtml": return "html";
            case "xlsx": return "xlsx";
            case "xml": return "docbook jats";
            default: return "";
        }
    }

    static String reader(String extension) {
        String list = readers(extension);
        return list.isEmpty() ? null : list.split(" ")[0];
    }

    static boolean modelInput(String ext) {
        return !ext.isEmpty() && " glb gltf obj stl ply fbx dae 3mf ".contains(" " + ext + " ");
    }

    static boolean archiveInput(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".tar.gz") || n.endsWith(".tar.xz") || n.endsWith(".tar.bz2")
            || " zip 7z tar cpio cab lzh lha iso rar ar tgz tbz tbz2 txz cbz cbr cbt cb7 ".contains(" " + NativeFormat.extensionOf(n) + " ");
    }

    static String imageCoder(String ext) {
        switch (ext) {
            case "jpg": case "jpeg": case "jpe": return "JPEG";
            case "png": return "PNG";
            case "pic": case "pict": return "PCT";
            case "ima": case "dcm": return "DCM";
            default:
                return " bmp dds dpx fits gif ico pam pbm pct pcx pfm pgm pnm ppm psb psd ras sgi tga wbmp xbm xpm qoi ".contains(" " + ext + " ")
                    ? ext.toUpperCase(Locale.ROOT) : null;
        }
    }
}
