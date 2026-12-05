// Minimal, read-only HTML facade for scripts running in AndroidX JavaScriptEngine.
// The only available document is the app's sanitized timetable snapshot.
function installTimetableSnapshot(html, tree, sources) {
    const escape = value => String(value).replace(/[&<>"']/g, char => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[char]));
    const empty = new Set(['br', 'hr', 'col', 'wbr']);

    function htmlNode(value, parent) {
        if (typeof value === 'string') {
            return { type: 'text', nodeType: 3, data: value, textContent: value, outerHTML: escape(value), parentNode: parent, parent };
        }
        const attrs = Object.freeze(value.a || {});
        const tag = value.t;
        const node = {
            type: 'tag', nodeType: 1, name: tag, tagName: tag.toUpperCase(), localName: tag,
            parentNode: parent, parentElement: parent, parent,
            attribs: attrs, id: attrs.id || '', className: attrs.class || '',
            classList: Object.freeze({ contains: name => (attrs.class || '').split(/\s+/).includes(name) }),
            dataset: Object.fromEntries(Object.entries(attrs).filter(([name]) => name.startsWith('data-'))
                .map(([name, data]) => [name.slice(5), data])),
            getAttribute: name => attrs[String(name).toLowerCase()] ?? null,
            hasAttribute: name => String(name).toLowerCase() in attrs,
            get nodes() { return this.childNodes; },
            get innerHTML() { return childNodes.map(value => value.outerHTML).join(''); },
            get outerHTML() {
                const opening = '<' + tag + Object.entries(attrs).map(([key, value]) => ' ' + key + '="' + escape(value) + '"').join('') + '>';
                return empty.has(tag) ? opening : opening + this.innerHTML + '</' + tag + '>';
            },
            get textContent() { return childNodes.map(value => value.textContent).join(''); },
            get innerText() { return tag === 'br' ? '\n' : childNodes.map(value => value.innerText ?? value.textContent).join(''); },
            get firstChild() { return childNodes[0] || null; },
            get firstElementChild() { return childNodes.find(child => child.nodeType === 1) || null; },
            get rows() { return select(this, 'tr'); },
            get cells() { return this.childNodes.filter(child => child.localName === 'td' || child.localName === 'th'); },
            querySelectorAll(query) { return select(this, query); },
            querySelector(query) { return select(this, query)[0] || null; },
            getElementsByTagName(query) { return select(this, query); },
            getElementsByClassName(query) { return select(this, '.' + String(query).trim().split(/\s+/).join('.')); },
        };
        const childNodes = (value.c || []).map(child => htmlNode(child, node));
        childNodes.forEach((child, index) => Object.defineProperties(child, {
            nextSibling: { get: () => childNodes[index + 1] || null },
            previousSibling: { get: () => childNodes[index - 1] || null },
            next: { get: () => childNodes[index + 1] || null },
            prev: { get: () => childNodes[index - 1] || null },
        }));
        node.childNodes = childNodes;
        node.children = childNodes; // Cheerio-style access to text nodes is common in AISchedule parsers.
        return node;
    }

    function simpleMatch(node, source) {
        if (node.nodeType !== 1) return false;
        const excluded = source.match(/:not\(([^()]*(?:\([^()]*\))?[^()]*)\)$/);
        if (excluded) {
            if (simpleMatch(node, excluded[1])) return false;
            source = source.slice(0, excluded.index);
        }
        const pseudo = source.match(/:(?:first-child|nth-child\((\d+)\))$/);
        if (pseudo) {
            const index = node.parentNode?.childNodes.filter(child => child.nodeType === 1).indexOf(node);
            if (index !== Number(pseudo[1] || '1') - 1) return false;
            source = source.slice(0, pseudo.index);
        }
        for (const attr of source.matchAll(/\[([\w-]+)\s*(?:([*^$~]?=)\s*(["']?)(.*?)\3)?\]/g)) {
            const value = node.getAttribute(attr[1]);
            if (value === null) return false;
            const expected = attr[4];
            switch (attr[2]) {
                case '=': if (value !== expected) return false; break;
                case '^=': if (!value.startsWith(expected)) return false; break;
                case '$=': if (!value.endsWith(expected)) return false; break;
                case '*=': if (!value.includes(expected)) return false; break;
                case '~=': if (!value.split(/\s+/).includes(expected)) return false; break;
            }
        }
        source = source.replace(/\[[^\]]*\]/g, '');
        const tag = source.match(/^(\*|[a-z][\w-]*)/i)?.[0];
        if (tag && tag !== '*' && node.localName !== tag.toLowerCase()) return false;
        const id = source.match(/#([\w-]+)/)?.[1];
        if (id && node.id !== id) return false;
        for (const cssClass of source.matchAll(/\.([\w-]+)/g)) {
            if (!node.className.split(/\s+/).includes(cssClass[1])) return false;
        }
        return !source.replace(/^(\*|[a-z][\w-]*)/i, '').replace(/[#.][\w-]+/g, '').trim();
    }

    function selectorMatch(node, parts, index) {
        if (!simpleMatch(node, parts[index])) return false;
        if (index === 0) return true;
        if (parts[index - 1] === '>') return !!node.parentNode && selectorMatch(node.parentNode, parts, index - 2);
        let parent = node.parentNode;
        while (parent) {
            if (selectorMatch(parent, parts, index - 1)) return true;
            parent = parent.parentNode;
        }
        return false;
    }

    function select(root, query) {
        const selectors = String(query).split(',').filter(Boolean).slice(0, 24).map(part =>
            (part.match(/(?:\[[^\]]*\]|[^\s>\[])+|>/g) || []).slice(0, 12));
        const found = [];
        const walk = node => {
            for (const child of node.childNodes || []) {
                if (child.nodeType !== 1) continue;
                if (selectors.some(parts => parts.length && selectorMatch(child, parts, parts.length - 1))) found.push(child);
                walk(child);
            }
        };
        walk(root);
        return found;
    }

    const root = htmlNode(tree, null);
    const body = root.querySelector('body') || root;
    const doc = {
        documentElement: root, body, URL: 'https://ordo.invalid/timetable',
        getElementById: id => root.querySelector('#' + id),
        getElementsByClassName: query => root.getElementsByClassName(query),
        getElementsByTagName: query => root.getElementsByTagName(query),
        querySelector: query => root.querySelector(query), querySelectorAll: query => root.querySelectorAll(query),
    };

    function $ (query, context) {
        const nodes = typeof query === 'string' ? select(context || root, query) :
            query == null ? [] : Array.isArray(query) ? [...query] : [query];
        const elements = nodes.filter(value => value.nodeType === 1);
        const unique = items => [...new Set(items.filter(Boolean))];
        return Object.assign(nodes, {
            find: selector => $(unique(elements.flatMap(node => select(node, selector)))),
            parent: selector => $(unique(nodes.map(node => node.parentNode)).filter(node => !selector || simpleMatch(node, selector))),
            next: () => $(nodes.map(node => { let next = node.next; while (next?.nodeType === 3) next = next.next; return next; }).filter(Boolean)),
            prev: () => $(nodes.map(node => { let prev = node.prev; while (prev?.nodeType === 3) prev = prev.prev; return prev; }).filter(Boolean)),
            children: selector => $(elements.flatMap(node => node.childNodes.filter(child => child.nodeType === 1 && (!selector || simpleMatch(child, selector))))),
            contents: () => $(elements.flatMap(node => node.childNodes)),
            html: () => elements[0]?.innerHTML ?? null,
            text: () => nodes.map(node => node.textContent).join(''),
            attr: name => elements[0]?.getAttribute(name) ?? undefined,
            hasClass: name => elements.some(node => node.classList.contains(name)),
            eq: index => $(nodes.at(index)), first: () => $(nodes[0]), last: () => $(nodes.at(-1)),
            each: iterate => { nodes.forEach((node, i) => iterate.call(node, i, node)); return nodes; },
            get: index => index === undefined ? [...nodes] : nodes.at(index),
            toArray: () => [...nodes],
        });
    }

    const imports = { courses: [], preset: [], config: {}, comboRequested: false };
    const read = value => typeof value === 'string' ? JSON.parse(value) : value;
    const location = Object.freeze({ href: doc.URL, origin: 'https://ordo.invalid', pathname: '/timetable', protocol: 'https:' });
    const savedResponses = [
        [/\/kbcx\/xskbcx_cxXsgrkb\.html(?:[?#]|$)/i, 'zhengfang'],
        [/\/modules\/xskcb\/(?:xskcb|xsllsykb)\.do(?:[?#]|$)/i, 'wisedu'],
        [/\/thisSemesterCurriculum\/ajaxStudentSchedule\/callback\/?(?:[?#]|$)/i, 'urp'],
        [/\/app\.do\?[^#]*\bmethod=getKbcxAzc(?:[&#]|$)/i, 'qiangzhi'],
    ];
    async function readSnapshot(url) {
        const address = String(url);
        const response = text => ({ ok: true, status: 200, text: async () => text, json: async () => JSON.parse(text) });
        if (address === location.href) return response('<title>课表查询</title>' + html);
        const match = savedResponses.find(([pattern]) => pattern.test(address));
        const saved = match && sources.find(source => source.hint === match[1]);
        if (saved) return response(saved.data);
        throw new Error('Adapter network is disabled');
    }
    globalThis.window = globalThis;
    Object.assign(globalThis, {
        document: doc, $: $, jQuery: $, location,
        ordoTimetable: Object.freeze({ html, sources }),
        fetch: readSnapshot,
        console: Object.freeze({ log() {}, debug() {}, info() {}, warn() {}, error() {} }),
        setTimeout: callback => { Promise.resolve().then(callback); return 0; },
        clearTimeout: () => {},
        loadTool: async name => { if (name !== 'AIScheduleTools') throw new Error('Adapter tool unavailable'); },
        AIScheduleAlert: async () => true,
        AIScheduleConfirm: async () => false,
        AISchedulePrompt: async () => null,
        AIScheduleSelect: async () => null,
        shiguangBridge: Object.freeze({ showToast() {}, notifyTaskCompletion() {} }),
        shiguangBridgePromise: Object.freeze({
            showAlert: async () => true, showPrompt: async () => null,
            showSingleSelection: async () => null, showMultiSelection: async () => null,
            saveImportedCourses: async value => {
                const incoming = read(value);
                if (!Array.isArray(incoming)) return false;
                imports.courses.push(...incoming.slice(0, 400));
                return true;
            },
            savePresetTimeSlots: async value => { imports.preset = read(value); return Array.isArray(imports.preset); },
            saveCourseConfig: async value => { imports.config = read(value); return true; },
            saveComboSchedule: async () => { imports.comboRequested = true; return false; },
        }),
        __ordoImports: imports,
    });
    return 'ready';
}
