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
    const found = [];
    const items = document.querySelectorAll('a,button,span,div,p,strong,[role="button"]');
    for (let pos=0;pos<Math.min(items.length,6000) && found.length<300;pos++) {
        const node = items[pos];
        if (!(node instanceof HTMLElement) || node.childElementCount || !node.getClientRects().length) continue;
        const name = node.innerText.trim();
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
