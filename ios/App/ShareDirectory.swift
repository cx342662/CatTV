import CatTVCore
import WebKit

struct ShareFileRow: Identifiable, Equatable {
    let id: Int
    let name: String
    let isFolder: Bool
}

// A play gesture can open one unambiguous folder and one file. A plain
// browse request never creates this state. Do not infer a login from a profile.
struct SharePlayAttempt {
    let target: CloudEpisodeTarget?
    private var enteredFolder = false
    private(set) var awaitingVideo = false
    private let deadline: TimeInterval

    init(target: CloudEpisodeTarget?, now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        self.target = target
        deadline = now + 20
    }

    func expired(at now: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        now >= deadline
    }

    static func permits(video: Video, line: PlaybackLine, episode: Episode, target: CloudEpisodeTarget?) -> Bool {
        guard !PlaybackLine.isPreview(line.name), !PlaybackLine.isPreview(episode.name) else { return false }
        if target != nil { return true }
        // A missing target might mean conflicting season numbers, a collection
        // or a preview. Accept only a film label or a single-share selector.
        guard video.suggestedKind != .tv, video.seasonNumber(of: episode, in: line) == nil else { return false }
        let label = episode.name.trimmingCharacters(in: .whitespacesAndNewlines)
        return PlaybackLine.isMovieFeatureLabel(label) ||
            label.range(of: #"^(?:分享|网盘分享|夸克网盘|百度网盘|UC网盘|115网盘|阿里云盘)\s*\d{0,3}$"#, options: .regularExpression) != nil
    }

    mutating func choose(_ files: [ShareFileRow]) -> ShareFileRow? {
        guard !awaitingVideo, !files.isEmpty, files.count < 300 else { return nil }
        if files.count == 1, let folder = files.first, folder.isFolder, !enteredFolder {
            enteredFolder = true
            return folder
        }
        guard files.allSatisfy({ !$0.isFolder }) else { return nil }
        let row: ShareFileRow
        if let target {
            guard let index = target.uniqueFileIndex(in: files.map(\.name)) else { return nil }
            row = files[index]
        } else {
            guard files.count == 1, let only = files.first else { return nil }
            let title = (only.name as NSString).deletingPathExtension
            guard MediaSeason.number(title) == nil, CloudEpisodeTarget(episode: title, season: nil) == nil,
                  title.range(of: #"(?i)(?:第\s*[\d一二三四五六七八九十百]+\s*[集季话話]|(?:^|[._ -])(?:e|ep|episode|s)\s*\d+|(?:^|[._ -])\d{1,3}$|合集|合并|上下集)"#, options: .regularExpression) == nil else { return nil }
            row = only
        }
        guard !PlaybackLine.isPreview(row.name),
              row.name.range(of: #"(?i)sample|extras?|bonus|样片|特典|彩蛋|广告"#, options: .regularExpression) == nil else { return nil }
        awaitingVideo = true
        return row
    }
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

    // Use only the provider's visible status, never account or form fields.
    private static let unavailable = #"""
    if (location.href !== expected || !document.body) return false;
    // A hidden login template often remains mounted on a public error page.
    // Only inspect layout, never a field's contents.
    for (const field of document.querySelectorAll('input[type="password"]')) {
        if (!field.getClientRects().length || getComputedStyle(field).visibility !== 'visible') continue;
        let parent = field;
        while (parent && getComputedStyle(parent).opacity !== '0') parent = parent.parentElement;
        if (!parent) return false;
    }
    const messages = [
        "链接中有违规或违法内容无法查看", "分享的文件已经被取消了", "该分享已失效",
        "该链接已失效", "分享已取消", "分享已失效", "该分享不存在或已失效"
    ];
    // Keep block boundaries but join inline fragments. Ignore form and editor
    // subtrees even when the page renders a status beside the login panel.
    let text = '', visited = 0;
    function collect(node, depth) {
        if (++visited > 2048 || depth > 48 || text.length > 4096) return false;
        if (node.nodeType === Node.TEXT_NODE) {
            if (text.length + node.length > 4096) return false;
            text += node.data;
            return true;
        }
        if (!(node instanceof HTMLElement)) return true;
        if (node.matches('script,style,template,noscript,form,input,textarea,select,[contenteditable],[hidden]')) return true;
        const style = getComputedStyle(node);
        if (style.display === 'none' || style.visibility !== 'visible' || style.opacity === '0') return true;
        const block = node.tagName === 'BR' || !(style.display.startsWith('inline') || style.display === 'contents');
        if (block) text += '\n';
        for (const child of node.childNodes) if (!collect(child, depth + 1)) return false;
        if (block) text += '\n';
        return true;
    }
    // Discard a truncated line. A matching prefix of a longer sentence or file
    // name must never count as the provider refusing access.
    if (!collect(document.body, 0)) text = text.slice(0, text.lastIndexOf('\n') + 1);
    const lines = text.split(/\n+/).map(s => s.replace(/[\s，,。.!！、：:；;]/g, '')).filter(Boolean);
    for (let start = 0; start < lines.length; ++start) {
        let candidate = '';
        for (let i = start; i < lines.length; ++i) {
            candidate += lines[i];
            if (messages.includes(candidate)) return true;
            if (!messages.some(message => message.startsWith(candidate))) break;
        }
    }
    return false;
    """#

    static func isUnavailable(_ web: WKWebView, at url: URL, share: CloudShare) async -> Bool {
        guard share.allowsPage(url), url.host?.lowercased() == share.url.host?.lowercased(),
              share.provider == .baidu || share.provider == .quark || share.provider == .uc else { return false }
        return await withCheckedContinuation { continuation in
            web.callAsyncJavaScript(unavailable, arguments: ["expected": url.absoluteString], in: nil, in: .defaultClient) { result in
                continuation.resume(returning: (try? result.get() as? Bool) == true)
            }
        }
    }

    private static let list = #"""
    if (location.href !== expected || !document.body || document.querySelector('input[type="password"]')) return [];
    if (!globalThis.catTVListing) {
        const state = {dirty:false,interacted:false};
        for (const event of ['pointerdown','touchstart','keydown']) {
            document.addEventListener(event, e => { if (e.isTrusted) state.interacted = true; }, true);
        }
        const observer = new MutationObserver(() => { state.dirty = true; });
        observer.observe(document.documentElement, {childList:true, subtree:true, characterData:true,
            attributes:true, attributeFilter:['hidden','aria-hidden','aria-label','title','data-name']});
        globalThis.catTVListing = state;
    }
    globalThis.catTVListing.dirty = false;
    const found = [];
    // A mobile share may show only the directory name, date and item
    // count. Require one self-contained row; never touch the toolbar,
    // checkbox, "save to drive", or a link to another share.
    const folderPage = location.protocol === 'https:' &&
        ['pan.quark.cn','drive.uc.cn','115.com','115cdn.com'].includes(location.hostname) &&
        /^\/s\/[A-Za-z0-9_-]{3,160}(?:\/folder\/[A-Za-z0-9_-]+)?\/?$/.test(location.pathname);
    function folderRow(node, label) {
        if (!folderPage || !label || label.length>220 || /保存|转存|下载|登录|授权|删除|打开\s*app|去\s*app|全选|已选|举报|分享给|上传|购买|续费|提取码/i.test(label)) return false;
        if (node.closest('button,input,select,textarea,[role=checkbox],[role=switch],[role=menuitem],[aria-checked],[aria-disabled=true],nav,header,footer')) return false;
        const link = node.closest('a[href]');
        if (link && (link.origin!==location.origin || link.pathname.split('/')[2]!==location.pathname.split('/')[2] ||
                     !/^\/s\/[A-Za-z0-9_-]+\/folder\/[A-Za-z0-9_-]+\/?$/.test(link.pathname))) return false;
        let row = node;
        for (let i=0; i<3 && row.parentElement && row.parentElement!==document.body; ++i) {
            row = row.parentElement;
            if (row.childElementCount>12 || row.getElementsByTagName('*').length>64) break;
            const text = row.innerText.trim();
            if (!text.startsWith(label)) continue;
            const meta = text.slice(label.length).trim();
            if (/^\d{4}[-/.]\d{1,2}[-/.]\d{1,2}(?:\s+\d{1,2}:\d{2}(?::\d{2})?)?\s*[1-9]\d{0,5}\s*项$/.test(meta)) return true;
        }
        return false;
    }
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
        if (!name || name.length>220) continue;
        const video = /\.(mp4|mov|m4v|mkv|avi|ts|webm|flv|wmv|m2ts|mpeg|mpg)$/i.test(name);
        if (!video && !folderRow(node, label)) continue;
        if (/[\r\n/:\\]/.test(name) || node.closest('form,[contenteditable],[hidden],[inert],[aria-hidden="true"],[disabled],a[download],label')) continue;
        const style = getComputedStyle(node);
        if (style.visibility!=='visible' || style.pointerEvents==='none' || style.opacity==='0') continue;
        if (node.checkVisibility && !node.checkVisibility({checkOpacity:true,checkVisibilityCSS:true})) continue;
        const anchor = node.closest('a[href]');
        if (anchor && (anchor.protocol!=='https:' || anchor.origin!==location.origin)) continue;
        found.push({name,node,kind:video ? 'video' : 'folder'});
    }
    const descriptor = row => ({name:row.name,kind:row.kind});
    if (position<0) return found.map(descriptor);
    const row = found[position];
    if (!row || row.name!==selectedName || row.kind!==selectedKind) return [];
    if (row.kind==='folder' && found.some(other=>other!==row && other.name===row.name)) return [];
    if (typeof snapshot !== 'undefined' && snapshot !== null) {
        if (document.visibilityState !== "visible") return [];
        // Revalidate the complete displayed list immediately before an automatic
        // action. No credentials, submissions, downloads or modal interactions.
        if (globalThis.catTVListing.interacted || items.length>=6000 || found.length>=300 ||
            found.length!==snapshot.length || found.some((v,i)=>v.name!==snapshot[i].name || v.kind!==snapshot[i].kind) ||
            document.querySelector('dialog[open],[aria-modal=true],input[type=password],video') ||
            row.node.closest('form,[role=menuitem],[role=checkbox],[role=switch],[aria-checked],[aria-disabled=true],nav,header,footer,a[download]')) return [];
        const risky = /保存|转存|下载|授权|登录|删除|打开\s*app|去\s*app|上传|购买|续费|提取码|download|transfer|subscribe|delete|purchase|save|sign\s*in/i;
        const control = row.node.closest('button,a,[role=button]') || row.node;
        for (let parent=row.node;parent && parent!==document.body;parent=parent.parentElement) {
            if (risky.test([parent.title, parent.getAttribute('aria-label'), parent.getAttribute('data-action')].join(' ')) ||
                parent.matches('[onclick]') && risky.test(parent.getAttribute('onclick'))) return [];
        }
        if (risky.test(row.name) || risky.test(control.innerText) || risky.test(control.getAttribute('aria-label')||'') ||
            risky.test(control.title) || control.querySelector('input,select,textarea')) return [];
        const link = row.node.closest('a[href]');
        if (link && (link.origin!==location.origin || link.pathname.split('/')[2]!==location.pathname.split('/')[2] ||
            !/^\/(?:s|t)\/[A-Za-z0-9_-]+(?:\/folder\/[A-Za-z0-9_-]+)?\/?$/.test(link.pathname) ||
            link.search || link.hash)) return [];
        // A virtualized or partially loaded listing can hide other versions.
        if (document.querySelector('[aria-busy=true], [aria-rowcount="-1"]')) return [];
        const denied = /(?:请先|需先|必须|仅限).{0,10}(?:登录|转存|保存|购买|开通会员|下载客户端)|(?:保存|转存).{0,8}(?:后|才).{0,6}(?:播放|观看|查看)/;
        if (denied.test(document.body.innerText.slice(0,4096))) return [];
    }
    globalThis.catTVListing.openedVideo = row.kind==='video' ? location.href : null;
    row.node.scrollIntoView({block:'nearest'});
    row.node.click();
    return [descriptor(row)];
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

    static func read(_ web: WKWebView, at url: URL, choosing row: ShareFileRow? = nil,
                     checking snapshot: [ShareFileRow]? = nil) async throws -> [ShareFileRow] {
        var values: [String: Any] = ["expected": url.absoluteString, "position": row?.id ?? -1,
                                    "selectedName": row?.name ?? "", "selectedKind": row?.isFolder == true ? "folder" : "video"]
        if let snapshot {
            values["snapshot"] = snapshot.sorted { $0.id < $1.id }.map { ["name": $0.name, "kind": $0.isFolder ? "folder" : "video"] }
        }
        try Task.checkCancellation()
        let names: [[String: String]] = try await withCheckedThrowingContinuation { continuation in
            web.callAsyncJavaScript(list, arguments: values, in: nil, in: .defaultClient) { result in
                switch result {
                case .success(let value):
                    guard let files = value as? [[String: String]] else {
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
        return names.enumerated().compactMap { index, row -> ShareFileRow? in
            guard let name = row["name"], let kind = row["kind"], kind == "folder" || kind == "video" else { return nil }
            return ShareFileRow(id: index, name: name, isFolder: kind == "folder")
        }.sorted {
            if $0.isFolder != $1.isFolder { return !$0.isFolder }
            return $0.name.localizedStandardCompare($1.name) == .orderedAscending
        }
    }
}
