"""Adapt the audited Rollup bundles of the pinned engine for Android only."""

# The traversal graph runs in both a worker and the page fallback. Test the
# actual execution context, including that shared WASM memory can be created.
CAPABILITY = '''(()=>{try{return globalThis.crossOriginIsolated===true&&
typeof globalThis.SharedArrayBuffer==="function"&&
new WebAssembly.Memory({initial:1,maximum:1,shared:true}).buffer instanceof SharedArrayBuffer
}catch{return false}})()'''.replace("\n", "")

GRAPH_BUNDLES = {"assets/TraversionGraph-C4_1ChmS.js", "assets/TraversionGraph-Dzg3W34R.js"}
UI_BUNDLE = "assets/index-DrCO71zz.js"
PATCHED_FILES = GRAPH_BUNDLES | {UI_BUNDLE}


def adapt(path, text):
    if path in GRAPH_BUNDLES:
        anchor = "init(e,t=!1){this.handlers=e"
        replacement = ("init(e,t=!1){if(!" + CAPABILITY +
                       ')e=e.filter(h=>h.name!=="FFmpeg");this.handlers=e')
    elif path == UI_BUNDLE:
        anchor = 'A(`Could not find a valid conversion route between these formats.`);return'
        replacement = ('A(' + CAPABILITY + '?`Could not find a valid conversion route between these formats.`:' +
                       '/^tr(?:-|$)/i.test(navigator.language)?' +
                       '`Bu biçimler arasında kullanılabilir bir dönüştürme yolu yok. Android System WebView, FFmpeg için gereken çok iş parçacığını desteklemiyor.`:' +
                       '`No available conversion route between these formats. Android System WebView lacks the multithreading FFmpeg requires.`);return')
    else:
        raise ValueError(path)
    if text.count(anchor) != 1:
        raise ValueError(f"Expected one pinned engine hook in {path}")
    return text.replace(anchor, replacement, 1)
