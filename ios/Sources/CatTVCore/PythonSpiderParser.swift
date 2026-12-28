// The bridge evaluates only this bundled parser. External text is a string
// argument, never part of the program. Swift validates the resulting routes.
enum PythonSpiderParser {
    static let program = #"""
    function parsePythonSpider(source, maxSource) {
        'use strict';
        if (maxSource === undefined) maxSource = 2 * 1024 * 1024;
        let lineNo = 0, problem = '不支持的语句或表达式';
        const fail = () => { throw new Error(); };
        const require = condition => { if (!condition) fail(); };
        const quoted = token => token && token[0] === '"';
        const identifier = s => typeof s === 'string' && /^[a-zA-Z][a-zA-Z_0-9]{0,63}$/.test(s);

        // Group physical lines inside brackets. Quoted tokens keep a marker
        // so a string can never become a call, variable, operator or comment.
        function lines() {
            problem = '源文件超出读取限制';
            require(typeof source === 'string' && source.length <= maxSource && source.length <= 2 * 1024 * 1024);
            const rows = [], close = [], pairs = new Map([['(',')'],['[',']'],['{','}']]);
            let count = 0, indent = 0, indentChar, tokens = [], startLine = 0, doc = '';
            // Bound the source separately from the active syntax. Never split a
            // large file into an unbounded array of comments and empty strings.
            const input = source.replace(/\r\n?/g, '\n');
            let from = 0;
            while (from < input.length) {
                lineNo++;
                const end = input.indexOf('\n', from);
                const line = input.slice(from, end < 0 ? input.length : end);
                from = end < 0 ? input.length : end + 1;
                if (doc) {
                    const at = line.indexOf(doc);
                    if (at >= 0) {
                        require(/^[ \t]*(?:#.*)?$/.test(line.slice(at + 3)));
                        doc = '';
                    }
                    continue;
                }
                const prefix = line.match(/^[ \t]*/)[0];
                let i = prefix.length;
                if (i === line.length || line[i] === '#') continue;
                problem = '代码行过长或包含控制字符';
                require(i <= 256 && !/[\x00-\x1f\x7f\u2028\u2029]/.test(line.slice(i)));
                problem = '缩进不一致';
                // Keep one indentation style per script. Count Python tab
                // stops only in the prefix, never rewrite quoted text.
                if (i) {
                    if (!indentChar) indentChar = prefix[0];
                    require(prefix === indentChar.repeat(i));
                }
                if (!close.length) {
                    indent = i * (indentChar === '\t' ? 8 : 1);
                    startLine = lineNo;
                    // Only accept an unprefixed, standalone docstring at the
                    // start of a module, class or method. Do not skip assignments.
                    const delimiter = line.slice(i, i + 3);
                    if (delimiter === "'''" || delimiter === '"'.repeat(3)) {
                        problem = '文档字符串未闭合或包含其他语句';
                        const prev = rows[rows.length - 1];
                        require(!prev ? !indent : indent > prev.indent &&
                            ['class','def'].includes(prev.tokens[0]) && prev.tokens[prev.tokens.length - 1] === ':');
                        const at = line.indexOf(delimiter, i + 3);
                        if (at < 0) doc = delimiter;
                        else require(/^[ \t]*(?:#.*)?$/.test(line.slice(at + 3)));
                        continue;
                    }
                }
                problem = '单行代码过长';
                require(line.length <= 8192);
                while (i < line.length) {
                    const c = line[i++];
                    if (c === ' ') continue;
                    if (c === '#') break;
                    problem = '规则过于复杂';
                    require(++count <= 8192 && tokens.length < 384);
                    problem = '不支持的符号或字符串格式';
                    if (c === '"' || c === "'") {
                        let value = '"';
                        while (i < line.length && line[i] !== c) {
                            if (line[i] === '\\') {
                                i++;
                                require(i < line.length && "'\"\\".includes(line[i]));
                            }
                            value += line[i++];
                        }
                        require(line[i++] === c);
                        tokens.push(value);
                    } else if (/[a-zA-Z_0-9]/.test(c)) {
                        const start = i - 1;
                        while (i < line.length && /[a-zA-Z_0-9]/.test(line[i])) i++;
                        tokens.push(line.slice(start, i));
                    } else {
                        require('()[]{}:=,.+->'.includes(c));
                        if (pairs.has(c)) close.push(pairs.get(c));
                        if (')]}'.includes(c)) require(close.pop() === c);
                        require(close.length <= 5);
                        tokens.push(c);
                    }
                }
                if (!close.length && tokens.length) {
                    problem = '规则行数或缩进超过限制';
                    require(rows.length < 512 && indent <= 32);
                    rows.push({indent, tokens, line:startLine});
                    tokens = [];
                }
            }
            problem = '括号或文档字符串未闭合';
            require(!close.length && !doc);
            return rows;
        }

        // A failed conversion can offer an independent, already imported
        // CatPaw module. This hint cannot create a site, URL or request.
        function clientHint() {
            if (typeof source !== 'string' || source.length > maxSource || source.length > 2 * 1024 * 1024) return;
            const classes = new Set(), instances = new Set(), methods = new Set();
            let spider = false, method = '', from = 0, doc = '';
            const calls = new Set();
            while (from < source.length) {
                const end = source.indexOf('\n', from);
                const line = source.slice(from, end < 0 ? source.length : end);
                from = end < 0 ? source.length : end + 1;
                if (doc) { if (line.includes(doc)) doc = ''; continue; }
                const text = line.trimStart();
                if (!text || text.startsWith('#')) continue;
                const quote = text.slice(0,3);
                if (quote === '"'.repeat(3) || quote === "'''") {
                    if (!text.slice(3).includes(quote)) doc = quote;
                    continue;
                }
                if (line.length > 8192) continue;
                if (line === text) {
                    spider = /^class +Spider *[(:]/.test(text);
                    method = '';
                    const c = /^class +([A-Za-z][A-Za-z0-9_]{1,48})Client *[(:]/.exec(text);
                    if (c) classes.add(c[1]);
                }
                const visit = /^[a-zA-Z_][a-zA-Z0-9_]{0,63} *=[ \t]*([A-Za-z][A-Za-z0-9_]{1,48})Client *\(/.exec(text);
                if (visit) instances.add(visit[1]);
                if (!spider) continue;
                const def = /^def +([a-zA-Z_][a-zA-Z0-9_]{0,63}) *\( *self[ ,)]/.exec(text);
                if (def) { method = def[1]; methods.add(method); }
                if (method && /\.api *\(/.test(text.split('#',1)[0])) calls.add(method);
            }
            if (doc || classes.size !== 1 || instances.size !== 1 || !methods.has('playerContent') ||
                !calls.has('homeContent') || !calls.has('detailContent')) return;
            const label = classes.values().next().value;
            if (instances.has(label)) return label.toLowerCase();
        }

        const signatures = new Map([
            ['homeContent', ['$filter']], ['homeVideoContent', []],
            ['categoryContent', ['$t', '$pg', '$filter', null]],
            ['detailContent', ['$ids']], ['searchContent', ['$wd', '$quick', '$pg']],
            ['playerContent', ['$flag', '$play', null]],
            ['getName', []], ['init', [null]], ['destroy', []],
            ['manualVideoCheck', []], ['isVideoFormat', [null]]
        ]);
        const identity = new Map([['detailContent','$ids'], ['categoryContent','$t'],
                                  ['searchContent','$wd'], ['playerContent','$play']]);
        const fields = new Map(), globals = new Map(), methods = new Set(), routes = Object.create(null);
        const decoded = Object.freeze({});
        let name = '', method, args, locals, requested, returned;
        let tokens, pos;
        const peek = () => tokens[pos];
        const take = () => tokens[pos++];
        function eat(token) {
            if (peek() !== token) return false;
            pos++;
            return true;
        }
        const need = token => require(eat(token));
        function string() {
            require(quoted(peek()));
            return take().slice(1);
        }
        function ref(name) {
            if (args.has(name)) return undefined;
            return locals.has(name) ? locals.get(name) : globals.get(name);
        }
        function formatted() {
            require(['f','F'].includes(take()));
            const raw = string();
            // No Python interpolation. Substitute immutable string constants
            // only, and keep argument tokens out of the host and path.
            const parts = raw.split('?');
            require(parts.length <= 2);
            let expanded = 0;
            const base = parts[0].replace(/\{(self\.)?([a-zA-Z][a-zA-Z0-9_]*)\}/g, (_, self, key) => {
                const v = self ? fields.get(key) : ref(key);
                require(typeof v === 'string' && !/[{}?#]/.test(v));
                expanded += v.length;
                require(expanded <= 2048);
                return v;
            });
            require(base.length <= 2048 && !/[{}]/.test(base));
            if (parts.length === 1) return base;
            const params = Object.create(null);
            for (const pair of parts[1].split('&')) {
                const m = /^([a-zA-Z][a-zA-Z0-9_]*)=(.*)$/.exec(pair);
                require(m && Object.keys(params).length < 24 && safeKey(m[1], params));
                const arg = /^\{([a-zA-Z][a-zA-Z0-9_]*)(\[0\])?\}$/.exec(m[2]);
                if (arg) {
                    const token = args.get(arg[1]);
                    const alias = locals.get(arg[1]);
                    if (token) {
                        require((token === '$ids') === !!arg[2]);
                        params[m[1]] = token;
                    } else {
                        require(!arg[2] && alias && Object.getPrototypeOf(alias) === Object.prototype && alias.argument);
                        params[m[1]] = alias.argument;
                    }
                } else {
                    require(/^[a-zA-Z0-9_.~-]{0,128}$/.test(m[2]));
                    params[m[1]] = '=' + m[2];
                }
            }
            return {base, params};
        }
        function constant() {
            let value = '';
            do {
                if (quoted(peek())) value += string();
                else if (eat('self')) {
                    need('.');
                    require(fields.has(peek()));
                    value += fields.get(take());
                } else {
                    require(typeof ref(peek()) === 'string');
                    value += ref(take());
                }
                require(value.length <= 2048);
            } while (eat('+'));
            return value;
        }
        function address() {
            if (['f','F'].includes(peek()) && quoted(tokens[pos + 1])) return formatted();
            const v = ref(peek());
            if (v && typeof v.base === 'string' && v.params && Object.getPrototypeOf(v.params) === null) {
                take();
                return v;
            }
            return constant();
        }
        function symbol() {
            const key = take();
            const value = args.get(key);
            require(value);
            if (value === '$ids') { need('['); need('0'); need(']'); }
            return value;
        }
        function value() {
            if (quoted(peek()) || peek() === 'self' || typeof ref(peek()) === 'string') return '=' + constant();
            if (/^(?:0|[1-9][0-9]{0,8})$/.test(peek())) return '=' + take();
            if (peek() === 'str' && tokens[pos+1] === '(') {
                take(); need('('); const v = symbol(); need(')'); return v;
            }
            const alias = locals.get(peek());
            if (alias && Object.getPrototypeOf(alias) === Object.prototype && alias.argument) { take(); return alias.argument; }
            return symbol();
        }
        function safeKey(key, params) {
            return identifier(key) && !Object.prototype.hasOwnProperty.call(params,key) &&
                !/^(?:constructor|prototype|cookie|authorization|headers?|token|password|pwd|passcode|(?:is|need)?(?:vip|trial|preview|drm|pay|login|paid|locked))$/i.test(key.replace(/_/g,''));
        }
        function dictionary(direct = false) {
            const params = Object.create(null);
            need('{');
            while (!eat('}')) {
                const key = string();
                const emptyHeader = direct && ['header','headers'].includes(key);
                require(emptyHeader || safeKey(key, params));
                need(':');
                if (emptyHeader) { need('{'); need('}'); }
                else params[key] = value();
                if (peek() !== '}') need(',');
            }
            return params;
        }
        function fetchRoute() {
            problem = '仅支持同源 HTTPS 请求及明确的查询或 JSON 参数';
            require(!requested);
            const owner = take();
            need('.');
            const verb = take();
            const post = verb === 'post';
            require(owner === 'self' ? verb === 'fetch' || post : owner === 'requests' && (verb === 'get' || post));
            need('(');
            if (peek() === 'url' && tokens[pos+1] === '=') { take(); take(); }
            const target = address();
            const url = typeof target === 'string' ? target : target.base;
            require(/^https:\/\/[^\/?#\s]+(?:\/[^?#\s]*)?$/.test(url));
            let params = typeof target === 'string' ? Object.create(null) : target.params;
            if (post) require(!Object.keys(params).length);
            if (eat(',') && peek() !== ')') {
                require(!Object.keys(params).length);
                need(post ? 'json' : 'params');
                need('=');
                if (peek() === '{') params = dictionary();
                else {
                    params = locals.get(take());
                    require(params && Object.getPrototypeOf(params) === null);
                }
                eat(',');
            }
            need(')');
            const token = identity.get(method);
            require(!token || Object.values(params).includes(token));
            requested = {url, method:post ? 'POST' : 'GET', params};
        }
        function requestStart() {
            return peek() === 'requests' || (peek() === 'self' && ['fetch','post'].includes(tokens[pos+2]));
        }
        function response(allowRaw) {
            const loads = eat('json');
            if (loads) { need('.'); need('loads'); need('('); }
            if (!requested) fetchRoute();
            else {
                const local = locals.get(take());
                if (local === decoded && !loads) return decoded;
                require(local === requested);
            }
            problem = '只支持原样返回接口的 JSON 或文本';
            if (!loads && allowRaw && !peek()) return requested;
            need('.');
            if (loads) { need('text'); need(')'); }
            else if (!eat('text')) { need('json'); need('('); need(')'); }
            return decoded;
        }
        function statement() {
            problem = '不支持的语句或动态逻辑';
            require(!returned);
            if (method === 'manualVideoCheck' || method === 'isVideoFormat') {
                need('return');
                require(['False','0'].includes(take()));
                returned = true;
                return;
            }
            if (method === 'init' || method === 'destroy') {
                if (!eat('pass')) { need('return'); eat('None'); }
                returned = true;
                return;
            }
            if (method === 'getName') {
                need('return');
                name = constant();
                require(name.length <= 80 && !name.includes('://'));
                returned = true;
                return;
            }
            if (!eat('return')) {
                const key = take();
                require(identifier(key) && !['self','requests','json','str'].includes(key) && !args.has(key) && !locals.has(key));
                need('=');
                if (peek() === '{') locals.set(key,dictionary());
                else if (requestStart() || peek() === 'json' || (requested && locals.get(peek()) === requested)) {
                    locals.set(key, response(true));
                } else if (args.has(peek())) locals.set(key,{argument:symbol()});
                else locals.set(key,address());
                return;
            }
            if (peek() === '{') {
                require(method === 'playerContent' && !requested);
                const result = dictionary(true);
                require(result.url === '$play' && result.parse === '=0' &&
                    Object.keys(result).every(key => key === 'parse' || key === 'url' || (key === 'jx' && result.jx === '=0')));
                routes[method] = {url:'', method:'DIRECT', params:{}};
            } else {
                require(response(false) === decoded);
                routes[method] = requested;
            }
            returned = true;
        }
        function annotation() {
            const types = ['int','bool','str','dict','list','Dict','List','Any','None','Optional'];
            require(types.includes(take()));
            if (eat('[')) {
                require(types.includes(take()));
                if (eat(',')) require(types.includes(take()));
                need(']');
            }
        }
        function signature() {
            problem = '不支持的方法或参数签名';
            require(!method || returned);
            method = take();
            require(signatures.has(method) && !methods.has(method));
            methods.add(method);
            returned = false;
            requested = null;
            args = new Map();
            locals = new Map();
            const sig = signatures.get(method);
            need('('); need('self');
            while (eat(',') && peek() !== ')') {
                const arg = take();
                require(identifier(arg) && !['self','str','requests','json'].includes(arg) && !args.has(arg) && args.size < sig.length);
                args.set(arg,sig[args.size]);
                if (eat(':')) annotation();
                if (eat('=')) require(['0','1','True','False','None','"','"1'].includes(take()));
            }
            require(args.size === sig.length || (method === 'searchContent' && args.size === 2) ||
                (method === 'init' && args.size === 0));
            need(')');
            if (eat('-')) { need('>'); annotation(); }
            need(':');
            if (peek()) statement();
        }
        try {
            let spider = false, classIndent = 0, bodyIndent = 0;
            for (const row of lines()) {
                lineNo = row.line;
                problem = '不支持的导入、全局语句或 Spider 声明';
                tokens = row.tokens;
                pos = 0;
                if (!spider) {
                    require(!row.indent);
                    const declaration = tokens.join(' ');
                    if (['from base . spider import Spider', 'from base . spider import Spider as BaseSpider',
                         'from base . spider import Spider as _BaseSpider',
                         'import requests', 'import json'].includes(declaration)) continue;
                    if (declaration.startsWith('from typing import ')) {
                        require(tokens.length >= 4 && tokens.length % 2 === 0 && tokens.slice(3).every((v,i) =>
                            i % 2 === 0 ? ['List','Dict','Optional','Any'].includes(v) : v === ','));
                        continue;
                    }
                    if (tokens.length === 3 && /^[A-Z][A-Z0-9_]{0,63}$/.test(tokens[0]) &&
                        tokens[1] === '=' && quoted(tokens[2])) {
                        require(!globals.has(tokens[0]));
                        globals.set(tokens[0], tokens[2].slice(1));
                        continue;
                    }
                    require(['class Spider ( Spider ) :','class Spider ( BaseSpider ) :','class Spider ( _BaseSpider ) :',
                             'class Spider ( ) :','class Spider :'].includes(declaration));
                    spider = true;
                    continue;
                }
                problem = '类字段或缩进不受支持';
                if (!classIndent) classIndent = row.indent;
                require(classIndent > 0 && row.indent >= classIndent);
                if (row.indent === classIndent) {
                    if (eat('def')) signature();
                    else {
                        const key = take();
                        require(!method && identifier(key) && !fields.has(key));
                        need('=');
                        if (quoted(peek())) fields.set(key,string());
                        else { require(globals.has(peek())); fields.set(key, globals.get(take())); }
                    }
                } else {
                    if (!bodyIndent) bodyIndent = row.indent;
                    require(method && row.indent === bodyIndent);
                    statement();
                }
                require(pos === tokens.length);
            }
            problem = '缺少可识别的首页、详情或播放方法';
            require(returned && routes.homeContent && routes.detailContent && routes.playerContent);
            return JSON.stringify({name, routes});
        } catch (_) {
            const hint = clientHint();
            if (hint) return JSON.stringify({error:'此 PY 的首页和详情依赖自定义 Python 客户端。', moduleHint:hint});
            return JSON.stringify({error:(lineNo ? '第 ' + lineNo + ' 行，' : '') + problem + '。'});
        }
    }
    """#
}
