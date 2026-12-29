"use strict";
// Load only the pinned local standard library. The pseudo-origin never
// leaves WebKit. No package manager, external JS or native file bridge.
const catRuntime = (async () => {
    const origin = "https://runtime.invalid/";
    function unpack(name) {
        const value = catAssets[name];
        delete catAssets[name];
        const raw = atob(value);
        const bytes = new Uint8Array(raw.length);
        for (let i = 0; i < raw.length; ++i) bytes[i] = raw.charCodeAt(i);
        return bytes;
    }
    globalThis.fetch = async url => {
        const u = new URL(String(url));
        const name = u.pathname.slice(1);
        if (u.href !== origin + name || !Object.hasOwn(catAssets, name)) {
            throw Error("Offline runtime");
        }
        const mime = name.endsWith(".wasm") ? "application/wasm" : "application/octet-stream";
        return new Response(unpack(name), {headers: {"Content-Type": mime}});
    };
    const py = await loadPyodide({indexURL: origin, fullStdLib: false, stdout() {}, stderr() {}});
    await py.loadPackage(["ssl", "beautifulsoup4", "lxml", "pycryptodome", "cryptography"],
                         {messageCallback() {}, errorCallback() {}});
    py.runPython(new TextDecoder().decode(unpack("bridge.py")));
    const invoke = py.globals.get("_cat_invoke");
    return payload => invoke(JSON.stringify(payload));
})();
globalThis.catCall = async function(payload) {
    const invoke = await catRuntime;
    return invoke(payload);
};
