// The bridge evaluates only this bundled parser. External text is a string
// argument, never part of the program. Swift validates the resulting routes.
enum PythonSpiderParser {
    static let program = #"""
    function parsePythonSpider(source) {
        'use strict';
        const fail = () => { throw new Error(); };
        const require = condition => { if (!condition) fail(); };
        const quoted = token => token && token[0] === '"';
        const identifier = s => typeof s === 'string' && /^[a-zA-Z][a-zA-Z_0-9]{0,63}$/.test(s);

        // Group physical lines inside brackets. Quoted tokens keep a marker
        // so a string can never become a call, variable, operator or comment.
        function lines() {
            require(typeof source === 'string' && source.length <= 65536);
            const rows = [], close = [], pairs = new Map([['(',')'],['[',']'],['{','}']]);
            let count = 0, indent = 0, indentChar, tokens = [];
            for (const line of source.replace(/\r\n?/g, '\n').split('\n')) {
                require(line.length <= 2048);
                const prefix = line.match(/^[ \t]*/)[0];
                let i = prefix.length;
                require(!/[\x00-\x1f\x7f\u2028\u2029]/.test(line.slice(i)));
                if (i === line.length || line[i] === '#') continue;
                // Keep one indentation style per script. Count Python tab
                // stops only in the prefix, never rewrite quoted text.
                if (i) {
                    if (!indentChar) indentChar = prefix[0];
                    require(prefix === indentChar.repeat(i));
                }
                if (!close.length) indent = i * (indentChar === '\t' ? 8 : 1);
                while (i < line.length) {
                    const c = line[i++];
                    if (c === ' ') continue;
                    if (c === '#') break;
                    require(++count <= 4096 && tokens.length < 256);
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
                        require('()[]{}:=,.+'.includes(c));
                        if (pairs.has(c)) close.push(pairs.get(c));
                        if (')]}'.includes(c)) require(close.pop() === c);
                        require(close.length <= 5);
                        tokens.push(c);
                    }
                }
                if (!close.length && tokens.length) {
                    require(rows.length < 256 && indent <= 32);
                    rows.push({indent, tokens});
                    tokens = [];
                }
            }
            require(!close.length);
            return rows;
        }

        const signatures = new Map([
            ['homeContent', ['$filter']], ['homeVideoContent', []],
            ['categoryContent', ['$t', '$pg', '$filter', null]],
            ['detailContent', ['$ids']], ['searchContent', ['$wd', '$quick', '$pg']],
            ['playerContent', ['$flag', '$play', null]],
            ['getName', []], ['init', [null]], ['destroy', []]
        ]);
        const identity = new Map([['detailContent','$ids'], ['categoryContent','$t'],
                                  ['searchContent','$wd'], ['playerContent','$play']]);
        const fields = new Map(), methods = new Set(), routes = Object.create(null);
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
        function constant() {
            let value = '';
            do {
                if (quoted(peek())) value += string();
                else if (eat('self')) {
                    need('.');
                    require(fields.has(peek()));
                    value += fields.get(take());
                } else {
                    require(typeof locals.get(peek()) === 'string');
                    value += locals.get(take());
                }
                require(value.length <= 2048);
            } while (eat('+'));
            return value;
        }
        function value() {
            if (quoted(peek()) || peek() === 'self' || locals.has(peek())) return '=' + constant();
            const key = take();
            if (/^(?:0|[1-9][0-9]{0,8})$/.test(key)) return '=' + key;
            const symbol = args.get(key);
            require(symbol);
            if (symbol === '$ids') { need('['); need('0'); need(']'); }
            return symbol;
        }
        function dictionary() {
            const params = Object.create(null);
            need('{');
            while (!eat('}')) {
                const key = string();
                require(identifier(key) && !Object.prototype.hasOwnProperty.call(params,key));
                require(!/^(?:constructor|prototype|cookie|authorization|headers?|token|password|pwd|passcode|(?:is|need)?(?:vip|trial|preview|drm|pay|login|paid|locked))$/i.test(key.replace(/_/g,'')));
                need(':');
                params[key] = value();
                if (peek() !== '}') need(',');
            }
            return params;
        }
        function fetchRoute() {
            require(!requested);
            const owner = take();
            need('.');
            const verb = take();
            const post = verb === 'post';
            require(owner === 'self' ? verb === 'fetch' || post : owner === 'requests' && (verb === 'get' || post));
            need('(');
            const url = constant();
            require(/^https:\/\/[^\/?#\s]+(?:\/[^?#\s]*)?$/.test(url));
            let params = Object.create(null);
            if (eat(',') && peek() !== ')') {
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
        function statement() {
            require(!returned);
            if (method === 'init' || method === 'destroy') {
                if (!eat('pass')) { need('return'); eat('None'); }
                returned = true;
                return;
            }
            if (method === 'getName') {
                need('return');
                name = string();
                require(name.length <= 80 && !name.includes('://'));
                returned = true;
                return;
            }
            if (!eat('return')) {
                const key = take();
                require(identifier(key) && !['self','requests'].includes(key) && !args.has(key) && !locals.has(key));
                need('=');
                if (peek() === '{') locals.set(key,dictionary());
                else if (peek() === 'requests' || (peek() === 'self' && ['fetch','post'].includes(tokens[pos+2]))) {
                    fetchRoute();
                    locals.set(key, requested);
                } else locals.set(key,constant());
                return;
            }
            if (peek() === '{') {
                require(method === 'playerContent' && !requested);
                const result = dictionary();
                require(result.url === '$play' && result.parse === '=0' &&
                    Object.keys(result).every(key => key === 'parse' || key === 'url' || (key === 'jx' && result.jx === '=0')));
                routes[method] = {url:'', method:'DIRECT', params:{}};
            } else {
                if (!requested) fetchRoute();
                else require(locals.get(take()) === requested);
                need('.');
                if (!eat('text')) { need('json'); need('('); need(')'); }
                routes[method] = requested;
            }
            returned = true;
        }
        function signature() {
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
                require(identifier(arg) && arg !== 'self' && !args.has(arg) && args.size < sig.length);
                args.set(arg,sig[args.size]);
                if (eat('=')) require(['0','1','True','False','None','"','"1'].includes(take()));
            }
            require(args.size === sig.length || (method === 'searchContent' && args.size === 2) ||
                (method === 'init' && args.size === 0));
            need(')'); need(':');
            if (peek()) statement();
        }
        try {
            let spider = false, classIndent = 0, bodyIndent = 0;
            for (const row of lines()) {
                tokens = row.tokens;
                pos = 0;
                if (!spider) {
                    require(!row.indent);
                    const declaration = tokens.join(' ');
                    if (['from base . spider import Spider', 'from base . spider import Spider as BaseSpider',
                         'import requests', 'import json'].includes(declaration)) continue;
                    require(['class Spider ( Spider ) :','class Spider ( BaseSpider ) :'].includes(declaration));
                    spider = true;
                    continue;
                }
                if (!classIndent) classIndent = row.indent;
                require(classIndent > 0 && row.indent >= classIndent);
                if (row.indent === classIndent) {
                    if (eat('def')) signature();
                    else {
                        const key = take();
                        require(!method && identifier(key) && !fields.has(key));
                        need('=');
                        fields.set(key,string());
                    }
                } else {
                    if (!bodyIndent) bodyIndent = row.indent;
                    require(method && row.indent === bodyIndent);
                    statement();
                }
                require(pos === tokens.length);
            }
            require(returned && routes.homeContent && routes.detailContent && routes.playerContent);
            return JSON.stringify({name, routes});
        } catch (_) {
            return JSON.stringify({error:'此 PY 源超出本机支持的静态 HTTP 转发规则。'});
        }
    }
    """#
}
