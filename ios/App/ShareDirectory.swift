import CatTVCore
import WebKit

struct ShareFileRow: Identifiable, Equatable {
    let id: Int
    let name: String
}

@MainActor
enum ShareDirectory {
    static func sameFolder(_ url: URL, share: CloudShare) -> Bool {
        guard share.allowsPage(url), let page = CloudShare(url.absoluteString),
              share.provider == page.provider else { return false }
        let original = share.url.path.split(separator: "/")
        let present = page.url.path.split(separator: "/")
        return present.starts(with: original)
    }

    private static let list = #"""
    if (location.href !== expected || !document.body || document.querySelector('input[type="password"]')) return [];
    if (!globalThis.catTVListing) {
        const state = {dirty:false};
        const observer = new MutationObserver(() => { state.dirty = true; });
        observer.observe(document.documentElement, {childList:true, subtree:true, characterData:true,
            attributes:true, attributeFilter:['hidden','aria-hidden','aria-label','title','data-name']});
        globalThis.catTVListing = state;
    }
    globalThis.catTVListing.dirty = false;
    const found = [];
    const items = document.querySelectorAll('a,button,span,div,p,strong,b,em,li,td,[role="button"]');
    for (let pos=0;pos<Math.min(items.length,6000) && found.length<300;pos++) {
        const node = items[pos];
        if (!(node instanceof HTMLElement) || node.childElementCount || !node.getClientRects().length) continue;
        const label = node.innerText.trim();
        let name = label;
        const parts = label.split(/…|\.\.\./);
        if (parts.length === 2 && parts[0]) {
            // Prefer a complete name only when it agrees with the visible
            // prefix and suffix. Never search the whole row or click a sibling.
            const candidates = new Set();
            for (const owner of [node, node.parentElement]) {
                if (!owner || (owner !== node && owner.childElementCount !== 1)) continue;
                for (const attr of ['title', 'data-name', 'aria-label']) {
                    const value = (owner.getAttribute(attr) || '').trim();
                    if (value && value.startsWith(parts[0]) && value.endsWith(parts[1]) &&
                        !/(?:…|\.\.\.)/.test(value)) candidates.add(value);
                }
            }
            if (candidates.size !== 1) continue;
            name = candidates.values().next().value;
        }
        if (!name || name.length>220 || !/\.(mp4|mov|m4v|mkv|avi|ts|webm|flv|wmv|m2ts|mpeg|mpg)$/i.test(name)) continue;
        if (/[\r\n/:\\]/.test(name) || node.closest('form,[contenteditable],[hidden],[inert],[aria-hidden="true"],[disabled],a[download],label')) continue;
        const style = getComputedStyle(node);
        if (style.visibility!=='visible' || style.pointerEvents==='none' || style.opacity==='0') continue;
        if (node.checkVisibility && !node.checkVisibility({checkOpacity:true,checkVisibilityCSS:true})) continue;
        const anchor = node.closest('a[href]');
        if (anchor && (anchor.protocol!=='https:' || anchor.origin!==location.origin)) continue;
        found.push({name,node});
    }
    if (position<0) return found.map(row=>row.name);
    const row = found[position];
    if (!row || row.name!==selectedName) return [];
    row.node.scrollIntoView({block:'nearest'});
    row.node.click();
    return [row.name];
    """#

    // Share pages often change folders or finish login without a navigation.
    // Use the isolated client world. Never read form values or account cookies.
    static func changed(_ web: WKWebView, at url: URL) async -> Bool {
        let script = "return location.href === expected && (!globalThis.catTVListing || globalThis.catTVListing.dirty);"
        return await withCheckedContinuation { continuation in
            web.callAsyncJavaScript(script, arguments: ["expected": url.absoluteString], in: nil, in: .defaultClient) { result in
                continuation.resume(returning: (try? result.get() as? Bool) == true)
            }
        }
    }

    static func read(_ web: WKWebView, at url: URL, choosing row: ShareFileRow? = nil) async throws -> [ShareFileRow] {
        let values: [String: Any] = ["expected": url.absoluteString, "position": row?.id ?? -1, "selectedName": row?.name ?? ""]
        try Task.checkCancellation()
        let names: [String] = try await withCheckedThrowingContinuation { continuation in
            web.callAsyncJavaScript(list, arguments: values, in: nil, in: .defaultClient) { result in
                switch result {
                case .success(let value):
                    guard let files = value as? [String] else {
                        continuation.resume(throwing: SourceError.invalidConfiguration("网盘页面返回的文件列表格式无效。"))
                        return
                    }
                    continuation.resume(returning: files)
                case .failure(let error):
                    continuation.resume(throwing: error)
                }
            }
        }
        try Task.checkCancellation()
        return names.enumerated().map { ShareFileRow(id: $0.offset, name: $0.element) }.sorted {
            $0.name.localizedStandardCompare($1.name) == .orderedAscending
        }
    }
}
