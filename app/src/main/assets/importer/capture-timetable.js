// App-owned extraction code. It runs only after the user requests a capture.
(() => {
    "use strict";
    if (window.location.origin !== expectedOrigin ||
        (!schoolTimetable && window.location.protocol !== "https:")) return false;
    const tableIds = "#Table1,#kbtable,#kcb,#kblist_table,#kbgrid_table_0,table[id^='kbgrid_table'],table.datagrid,table.courseTable,table.timetable";
    const privateNodes = 'form,input,select,textarea,button,label,script,audio,video,iframe,object,embed,img,svg,style,link,meta,template,[hidden],[aria-hidden="true"],.account,.studentInfo,.student-info,.userInfo,.user-info,[id*="username" i],[id*="password" i],[class*="studentid" i],[class*="account-info" i]';
    const privateText = /(?:学号|学生姓名|登录账号|账号|账户|密码|手机号|身份证|student\s*(?:id|name)|user\s*name|password)\s*(?:[:：]|\s+\S)/i;
    const safeAttributes = /^(id|class|rowspan|colspan|title|data-(?:day|week|node|period|section|type|course))$/i;
    const weekday = /^(?:周|星期)?[一二三四五六日天]$|^(?:mon|tue|wed|thu|fri|sat|sun)(?:day)?$/i;
    function captureSchool() {
        const table = document.querySelector("table#kbtable");
        const form = document.querySelector("form#Form1");
        const termPattern = /^20\d{2}-20\d{2}-[123]$/;
        const datePattern = /^20\d{2}年\d{1,2}月\d{1,2}日?$/;
        const selector = form?.querySelector("select#xnxq01id");
        const week = form?.querySelector("select#zc");
        const zoom = form?.querySelector("input#sfFD");
        const asSubmitted = select => {
            if (!select) return true;
            const options = Array.from(select.options);
            const serverOption = options.filter(option => option.defaultSelected).pop() || options[0];
            return !serverOption || serverOption.value === select.value;
        };
        const term = termPattern.test(selector?.value || "") ? selector.value : null;
        const weekValue = /^\d{1,2}$/.test(week?.value || "") ? Number(week.value) : null;
        const school = {
            term,
            selectedWeek: weekValue >= 1 && weekValue <= 53 ? weekValue : null,
            termPending: !asSubmitted(selector) || !asSubmitted(week),
            compact: zoom?.checked === false,
            empty: Boolean(table && (table.rows.length <= 1 || table.rows.length === 2 &&
                /^备注\s*[:：]?$/.test(table.rows[1]?.cells[0]?.textContent.trim() || "")))
        };
        const schoolView = zoom ? (school.compact ? "kbcontent1" : "kbcontent") : null;
        const html = table ? cleanedTable(table, schoolView) : "";
        window[resultKey] = { html, sources: [], ready: false, school };
        const finish = calendar => {
            if (!window[resultKey] || location.origin !== expectedOrigin) return;
            window[resultKey] = { html, sources: [], ready: true, school: { ...school, ...calendar } };
        };
        if (!term || school.termPending || school.empty || !html) {
            finish(null);
            return true;
        }

        const abort = new AbortController();
        const timer = setTimeout(() => abort.abort(), 3500);
        const calendarUrl = new URL(schoolCalendarPath, expectedOrigin);
        const formFields = () => new URLSearchParams({ xnxq01id: term });

        async function calendarDocument(method) {
            const url = new URL(calendarUrl);
            if (method === "GET") url.search = formFields().toString();
            const response = await fetch(url, {
                method,
                body: method === "POST" ? formFields() : undefined,
                credentials: "same-origin", mode: "same-origin", redirect: "error", cache: "no-store",
                signal: abort.signal
            });
            if (!response.ok) return null;
            const charset = response.headers.get("content-type")?.match(/charset\s*=\s*["']?([\w-]+)/i)?.[1];
            let decoder;
            try { decoder = new TextDecoder(charset || "utf-8"); } catch (_) { return null; }
            const text = await boundedText(response, decoder);
            if (!text || /<input[^>]*type\s*=\s*["']?password/i.test(text)) return null;
            // DOMParser may fetch images or iframes in inert documents. Retain only calendar structures.
            const markup = text.replace(/<(script|style)\b[^>]*>[\s\S]*?<\/\1\s*>/gi, "")
                .replace(/<\/?([\w:-]+)\b[^>]*>/g, (tag, name) =>
                    /^(?:form|select|option|table|thead|tbody|tfoot|tr|td|th)$/i.test(name) ? tag : "");
            return new DOMParser().parseFromString(markup, "text/html");
        }

        function calendarDate(doc) {
            for (const calendarTable of doc.querySelectorAll("table")) {
                let mondayColumn = -1;
                for (const row of calendarTable.rows) {
                    const cells = Array.from(row.cells);
                    const dayColumn = cells.findIndex(cell => /^(?:星期|周)一$/.test(cell.textContent.trim()));
                    if (dayColumn !== -1) {
                        mondayColumn = dayColumn;
                        continue;
                    }
                    const weekOne = cells.slice(0, 2).findIndex(cell => /^(?:第\s*)?(?:1|一)\s*周?$/.test(cell.textContent.trim()));
                    if (weekOne === -1) continue;
                    const dated = mondayColumn > weekOne ? cells[mondayColumn] :
                        cells.slice(weekOne + 1).find(cell => datePattern.test(cell.getAttribute("title")?.trim() || ""));
                    const mondayTitle = dated?.getAttribute("title")?.trim();
                    if (mondayTitle && datePattern.test(mondayTitle)) return mondayTitle;
                }
            }
            return null;
        }

        (async () => {
            let result = await calendarDocument("GET");
            let returnedTerm = result?.querySelector("select#xnxq01id")?.value;
            let mondayTitle = returnedTerm === term ? calendarDate(result) : null;
            const calendarForm = result?.querySelector("select#xnxq01id")?.closest("form");
            const action = new URL(calendarForm?.getAttribute("action") || schoolCalendarPath, calendarUrl);
            if (!mondayTitle && calendarForm?.method === "post" && action.origin === expectedOrigin &&
                action.pathname === schoolCalendarPath && !action.search && !action.username && !action.password) {
                result = await calendarDocument("POST");
                returnedTerm = result?.querySelector("select#xnxq01id")?.value;
                mondayTitle = returnedTerm === term ? calendarDate(result) : null;
            }
            return mondayTitle ? { calendarTerm: returnedTerm, mondayTitle } : null;
        })().then(finish, () => finish(null)).finally(() => clearTimeout(timer));
        return true;
    }

    if (schoolTimetable) return captureSchool();

    const documents = [document];
    for (const current of documents) {
        for (const frame of Array.from(current.querySelectorAll('iframe,frame')).slice(0, 12)) {
            if (documents.length >= 8) break;
            try {
                const child = frame.contentWindow;
                if (child?.location.origin === expectedOrigin && child.document && !documents.includes(child.document)) {
                    documents.push(child.document);
                }
            } catch (_) { /* Federated frames have their own origin. */ }
        }
    }

    function timetableTable(table) {
        if (table.matches(tableIds)) return !table.querySelector('input[type="password"]');
        const labels = Array.from(table.querySelectorAll('tr')).slice(0, 4)
            .flatMap(row => Array.from(row.cells || []).map(cell => cell.textContent.trim()));
        const heading = labels.some(text => /课程名称|课程名|上课时间|上课周次/.test(text));
        return labels.filter(text => weekday.test(text)).length >= 4 ||
            (heading && labels.some(text => /星期|节次|地点|教师|周次/.test(text)));
    }

    function cleanedTable(table, schoolView = null) {
        if (table.querySelectorAll('*').length > 7500 || table.textContent.length > 135000) return '';
        const clone = table.cloneNode(true);
        // Some old systems use a form as the timetable's outer wrapper. Standalone controls are still dropped.
        clone.querySelectorAll(privateNodes).forEach(node => node.remove());
        // Qiangzhi ships both variants in the same cell. The form reflects the selected view
        // even when the server's initial inline visibility still points to the other variant.
        if (schoolView && clone.querySelector('.' + schoolView)) {
            clone.querySelectorAll('.kbcontent,.kbcontent1').forEach(node => {
                if (!node.classList.contains(schoolView)) node.remove();
                else {
                    node.style.removeProperty('display');
                    node.style.removeProperty('visibility');
                }
            });
        }
        clone.querySelectorAll('[style]').forEach(node => {
            if (/(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*hidden)\b/i.test(node.getAttribute('style'))) node.remove();
        });
        const walker = table.ownerDocument.createTreeWalker(clone, NodeFilter.SHOW_COMMENT);
        const comments = [];
        while (walker.nextNode()) comments.push(walker.currentNode);
        comments.forEach(comment => comment.remove());
        clone.querySelectorAll('tr').forEach(row => {
            if (Array.from(row.cells).some(cell => privateText.test(cell.textContent.trim()))) row.remove();
        });
        [clone, ...clone.querySelectorAll('*')].forEach(node => {
            for (const attribute of Array.from(node.attributes)) {
                const fontColor = node.localName === 'font' && attribute.name === 'color' && /^(?:#[0-9a-f]{3,8}|[a-z]{3,20})$/i.test(attribute.value);
                if ((!fontColor && !safeAttributes.test(attribute.name)) || attribute.value.length > 200 || privateText.test(attribute.value)) {
                    node.removeAttribute(attribute.name);
                }
            }
        });
        return clone.outerHTML;
    }

    // Keep only the timetable statements that the local EAMS parser understands. No script is replayed.
    function eamsStatements(text) {
        if (text.length > 350000 || !text.includes('new TaskActivity') || !text.includes('.activities[')) return '';
        const statements = text.match(/(?:\b(?:var\s+|let\s+|const\s+)?(?:actTeacherName|unitCount)\s*=\s*(?:\d{1,2}|"[^"\r\n]{0,160}"|'[^'\r\n]{0,160}')\s*;|\b(?:var\s+)?activity\s*=\s*new\s+TaskActivity\((?:(?:"(?:[^"\\\r\n]|\\.)*")|(?:'(?:[^'\\\r\n]|\\.)*')|[^()"'\r\n]){1,1300}\)\s*;|\bindex\s*=\s*\d{1,3}(?:\s*\*\s*(?:unitCount|\d{1,2})\s*\+\s*\d{1,2})?\s*;|\btable\w*\.activities\[index\](?:\[table\w*\.activities\[index\]\.length\]\s*=\s*activity|\.push\(activity\))\s*;)/g) || [];
        if (statements.length < 2 || statements.some(value => privateText.test(value))) return '';
        const normalized = statements.slice(0, 1800).map(statement => statement.replace(
            /^(index\s*=\s*\d{1,2}\s*\*\s*)\d{1,2}(\s*\+\s*\d{1,2}\s*;)$/, '$1unitCount$2'));
        return '<script>' + normalized.join('\n').replace(/</g, '\\u003c') + '</script>';
    }

    let html = '';
    for (const doc of documents) {
        const tables = Array.from(doc.querySelectorAll('table')).slice(0, 96).filter(timetableTable);
        for (const table of tables.slice(0, 12)) {
            // A nested timetable should not also be copied inside its parent layout table.
            if (tables.some(child => child !== table && table.contains(child))) continue;
            const cleaned = cleanedTable(table);
            if (html.length + cleaned.length <= 155000) html += cleaned;
        }
        for (const script of Array.from(doc.querySelectorAll('script:not([src])')).slice(0, 80)) {
            const statements = eamsStatements(script.textContent);
            if (html.length + statements.length <= 155000) html += statements;
        }
    }

    const field = (doc, names, pattern) => {
        for (const name of names) {
            const query = new URL(doc.location.href).searchParams.get(name);
            if (query && pattern.test(query)) return query;
            const termField = doc.querySelector(`select[name="${name}"],select[id="${name}"],input[type="hidden"][name="${name}"]`);
            if (termField?.value && pattern.test(termField.value)) return termField.value;
        }
        return '';
    };
    const zfSuffix = /\/kbcx\/xskbcx_cxXsgrkb\.html$/i;
    const wiseduSuffix = /\/(?:jwapp|gsapp)\/sys\/wdkb(?:app)?\/modules\/xskcb\/(?:xskcb|xsllsykb)\.do$/i;
    const urpSuffix = /\/student\/courseSelect\/thisSemesterCurriculum\/ajaxStudentSchedule\/callback\/?$/i;
    const qzSuffix = /\/app\.do$/i;
    const candidates = new Map();
    function remember(url, doc) {
        if (url.origin !== expectedOrigin || url.protocol !== 'https:' || url.username || url.password || candidates.size >= 8) return;
        const base = new URL(url.origin + url.pathname);
        const original = url.searchParams;
        if (zfSuffix.test(url.pathname)) {
            const yearPattern = /^20\d{2}$/;
            const termPattern = /^(?:1|2|3|12|16|24|27)$/;
            const year = yearPattern.test(original.get('xnm') || '') ? original.get('xnm') : field(doc, ['xnm','xnmgl','xn'], yearPattern);
            const term = termPattern.test(original.get('xqm') || '') ? original.get('xqm') : field(doc, ['xqm','xqmgl','xq'], termPattern);
            if (year && term) {
                // N2151 is the timetable function identifier and carries no account or session information.
                base.searchParams.set('gnmkdm', 'N2151');
                candidates.set('zhengfang', { url: base, kind: 'zhengfang', form: new URLSearchParams({xnm: year, xqm: term, kzlx: 'ck', xsdm: '', kclbdm: ''}) });
            }
        } else if (wiseduSuffix.test(url.pathname)) {
            const termPattern = /^20\d{2}(?:[-/0-9]{0,10})$/;
            const term = termPattern.test(original.get('XNXQDM') || '') ? original.get('XNXQDM') : field(doc, ['XNXQDM','xnxqdm'], termPattern);
            candidates.set('wisedu:' + base.pathname, { url: base, kind: 'wisedu', form: new URLSearchParams(term ? { XNXQDM: term } : {}) });
        } else if (urpSuffix.test(url.pathname)) {
            candidates.set('urp', { url: base, kind: 'urp' });
        } else if (qzSuffix.test(url.pathname) && original.get('method') === 'getKbcxAzc') {
            base.searchParams.set('method', 'getKbcxAzc');
            for (const key of ['zc','xnxq']) {
                const value = original.get(key);
                if (value && /^\d[\d-]{0,12}$/.test(value)) base.searchParams.set(key, value);
            }
            candidates.set('qiangzhi', { url: base, kind: 'qiangzhi' });
        }
    }

    for (const doc of documents) {
        const current = new URL(doc.location.href);
        remember(current, doc);
        const known = current.pathname.match(/^(.*\/kbcx\/)[^/]*xskbcx[^/]*\.html$/i);
        if (known) remember(new URL(known[1] + 'xskbcx_cxXsgrkb.html', current.origin), doc);
        const urp = current.pathname.match(/^(.*\/student\/courseSelect\/thisSemesterCurriculum)(?:\/[^?]*)?$/i);
        if (urp) remember(new URL(urp[1] + '/ajaxStudentSchedule/callback', current.origin), doc);
        for (const entry of doc.defaultView.performance.getEntriesByType('resource').slice(-90)) {
            try { remember(new URL(entry.name), doc); } catch (_) { /* Not a schedule endpoint. */ }
        }
    }

    const zfKeys = 'kcmc kch kch_id kcdm cdmc jsmc xm xm_js jsxm xqj jcs jc zcd'.split(' ');
    const hallKeys = 'KCM KCMC KCH JASMC JASDM SKJS SKJSXM SKXQ KSJC JSJC SKZC ZCMC'.split(' ');
    const qzKeys = 'kcmc kcxsmc kch kcdm jsxm xm jsmc jxcdmc xq xqj ksjc jsjc kcsj kkzc zc zcd day startNode endNode kssj jssj week room teacher'.split(' ');
    const urpKeys = 'courseName courseNumber courseCode attendClassTeacher teachingBuildingName classroomName classDay classSessions continuingSession classWeek weekDescription'.split(' ');
    function row(value, keys) {
        const filtered = {};
        for (const key of keys) {
            const item = value?.[key];
            if (typeof item === 'number') filtered[key] = item;
            if (typeof item === 'string' && item.length <= 400 && !privateText.test(item)) filtered[key] = item;
        }
        return filtered;
    }
    function rows(value, keys) {
        return Array.isArray(value) ? value.slice(0, 400).map(item => row(item, keys)).filter(item => Object.keys(item).length) : [];
    }
    function onlyTimetable(result, kind) {
        if (kind === 'zhengfang') return { kbList: rows(result?.kbList ?? result?.data?.kbList, zfKeys) };
        if (kind === 'wisedu') return { datas: { xskcb: { rows: rows(result?.datas?.xskcb?.rows ?? result?.datas?.xsllsykb?.rows, hallKeys) } } };
        if (kind === 'qiangzhi') return rows(Array.isArray(result) ? result : (result?.data ?? result?.result ?? result?.rows ?? result?.kbList ?? result?.list), qzKeys);
        const list = result?.dateList ?? result?.data?.dateList;
        return { dateList: Array.isArray(list) ? list.slice(0, 40).map(date => ({
            ...row(date, ['classDay']),
            selectCourseList: Array.isArray(date?.selectCourseList) ? date.selectCourseList.slice(0, 120).map(course => ({
                ...row(course, urpKeys), timeAndPlaceList: rows(course?.timeAndPlaceList, urpKeys)
            })) : []
        })) : [] };
    }
    async function boundedText(response, decoder) {
        if (!response.ok || !response.body) return null;
        const reader = response.body.getReader();
        let size = 0;
        let text = '';
        try {
            for (;;) {
                const next = await reader.read();
                if (next.done) break;
                size += next.value.byteLength;
                if (size > 480000) return null;
                text += decoder.decode(next.value, { stream: true });
            }
            return text + decoder.decode();
        } finally { try { await reader.cancel(); } catch (_) { } }
    }

    async function boundedJson(response) {
        const text = await boundedText(response, new TextDecoder());
        return text == null ? null : JSON.parse(text);
    }

    window[resultKey] = { html, sources: [], ready: false };
    const abort = new AbortController();
    const timer = setTimeout(() => abort.abort(), 3900);
    Promise.allSettled(Array.from(candidates.values()).slice(0, 4).map(async ({url, kind, form}) => {
        const response = await fetch(url, {
            method: form ? 'POST' : 'GET', body: form || undefined,
            headers: { 'Accept': 'application/json', 'X-Requested-With': 'XMLHttpRequest' },
            credentials: 'same-origin', mode: 'same-origin', redirect: 'error', signal: abort.signal,
            cache: 'no-store'
        });
        const raw = await boundedJson(response);
        if (!raw) return null;
        return { hint: kind, data: JSON.stringify(onlyTimetable(raw, kind)) };
    })).then(results => {
        clearTimeout(timer);
        if (!window[resultKey] || location.origin !== expectedOrigin) return;
        const sources = [];
        let size = html.length;
        for (const result of results) {
            if (result.status !== 'fulfilled' || !result.value) continue;
            size += result.value.data.length;
            if (size <= 245000) sources.push(result.value);
        }
        window[resultKey] = { html, sources, ready: true };
    });
    return true;
})();
