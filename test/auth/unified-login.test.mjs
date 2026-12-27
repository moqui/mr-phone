import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const mobilePath = path.resolve(__dirname, '../../icons/mobile.js');

async function runMobile({ pathname = '/phone', search = '', hash = '#inbox', fetchStatus = 401, withBridge = true } = {}) {
    const src = fs.readFileSync(mobilePath, 'utf8');
    const calls = [];
    const order = [];
    const listeners = {};

    function makeEl(extra = {}) {
        return Object.assign({
            hidden: false,
            open: false,
            textContent: '',
            value: '',
            href: '',
            className: '',
            children: [],
            dataset: {},
            onclick: null,
            onsubmit: null,
            onsearch: null,
            onclose: null,
            setAttribute() {},
            addEventListener() {},
            close() { this.open = false; },
            showModal() { this.open = true; },
            focus() {},
            querySelector() { return makeEl(); },
            querySelectorAll() { return []; },
            replaceChildren() { order.push('clear'); this.children = []; },
            append(...items) { this.children.push(...items); },
            content: { cloneNode() { return makeEl(); } }
        }, extra);
    }

    const listEl = makeEl();
    const statusEl = makeEl();
    const nextEl = makeEl();
    const bySelector = {
        'ol': listEl,
        '[role="status"]': statusEl,
        '#next': nextEl,
        '#archive': makeEl(),
        'input': makeEl(),
        '#compose': makeEl(),
        '#manage': makeEl(),
        '#filter': makeEl(),
        '#tools': makeEl(),
        '#deviceChats': makeEl(),
        '#keypad': null,
        '#actions': makeEl(),
        '#textLine': makeEl(),
        '#recipient': makeEl(),
        '#lineStatus': makeEl(),
        '#lines': makeEl(),
        '#systemText': makeEl(),
        '#cancelText': makeEl(),
        '#newText': makeEl(),
        '#handoff': makeEl(),
        '#chooseApp': makeEl(),
        '#otherApp': makeEl(),
        '#dismiss': makeEl(),
        '#shareError': makeEl(),
        'form': makeEl(),
        'h1': makeEl()
    };

    const windowObj = {
        moquiDesktop: withBridge ? {
            requireSignIn: async (opts) => {
                order.push('requireSignIn');
                calls.push(opts);
            }
        } : undefined,
        addEventListener(type, fn) {
            (listeners[type] ||= []).push(fn);
        },
        location: { pathname, hash, search }
    };

    const sandbox = {
        window: windowObj,
        location: windowObj.location,
        navigator: {},
        history: { state: null, replaceState() {} },
        document: {
            hidden: false,
            body: { dataset: {} },
            querySelector: (sel) => (sel in bySelector ? bySelector[sel] : makeEl()),
            querySelectorAll: () => [],
            createElement: () => makeEl(),
            addEventListener() {}
        },
        fetch: async (_url, opts) => {
            if (opts?.headers?.['X-Moqui-Saved']) {
                return { ok: false, status: 404, headers: new Headers(), json: async () => ({}) };
            }
            return {
                ok: fetchStatus >= 200 && fetchStatus < 300,
                status: fetchStatus,
                headers: new Headers(),
                json: async () => ({ rows: [], calls: [], last: 0 })
            };
        },
        URLSearchParams,
        Headers,
        AbortController,
        setTimeout,
        clearTimeout,
        Promise
    };

    vm.runInNewContext(src, sandbox, { filename: 'mobile.js' });
    for (const fn of listeners.pageshow || []) {
        await fn();
    }
    return { calls, order, statusEl };
}

test('mobile.js calls requireSignIn before fallback on 401 in calls view (denied callback)', async () => {
    const { calls, order } = await runMobile({ pathname: '/phone', search: '?tab=calls', hash: '#calls', fetchStatus: 401 });
    assert.equal(calls.length, 1);
    assert.deepEqual(JSON.parse(JSON.stringify(calls[0])), {
        reason: 'session_expired',
        returnPath: '/phone#calls'
    });
    assert.equal(order.indexOf('requireSignIn') >= 0, true);
    assert.equal(order.indexOf('requireSignIn') < order.lastIndexOf('clear'), true);
});

test('mobile.js calls requireSignIn before fallback on 401/403 in server list view', async () => {
    const { calls, order } = await runMobile({ pathname: '/phone', hash: '#inbox', fetchStatus: 403 });
    assert.equal(calls.length, 1);
    assert.deepEqual(JSON.parse(JSON.stringify(calls[0])), {
        reason: 'session_expired',
        returnPath: '/phone#inbox'
    });
    assert.equal(order.indexOf('requireSignIn') >= 0, true);
    assert.equal(order.indexOf('requireSignIn') < order.lastIndexOf('clear'), true);
});

test('mobile.js falls back cleanly when moquiDesktop.requireSignIn is absent', async () => {
    const { calls, statusEl } = await runMobile({ pathname: '/phone', fetchStatus: 401, withBridge: false });
    assert.equal(calls.length, 0);
    assert.equal(statusEl.textContent, 'Could not load the list.');
});
