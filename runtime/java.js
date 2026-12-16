/*
 * Java-in-the-browser stdlib for lyn-java (.lynj).
 * Parsed by runtime/build.mjs into runtime/dist/java.json so pages ship ONLY the helpers they call.
 */
(({ php, global }) => {
  function isMap(v) {
    return v !== null && typeof v === 'object' && !Array.isArray(v);
  }
  function toStr(v) {
    return v === null || v === undefined ? '' : String(v);
  }
  function toNum(v) {
    const n = Number(v);
    return Number.isNaN(n) ? 0 : n;
  }
  function lynPermissions() {
    if (Array.isArray(global.__lyn_permissions)) return global.__lyn_permissions;
    if (global.document && typeof global.document.querySelector === 'function') {
      const meta = global.document.querySelector('meta[name="lyn-permissions"]');
      if (meta) {
        try {
          const parsed = JSON.parse(meta.getAttribute('content') || '[]');
          if (Array.isArray(parsed)) return parsed;
        } catch (_) {}
      }
    }
    return [];
  }

  const jv = {
    truthy(v) {
      return v !== false && v !== null && v !== undefined && v !== '' && v !== 0;
    },
    str(v) {
      return toStr(v);
    },
    num(v) {
      return toNum(v);
    },
    eq(a, b) {
      return a === b || (a != null && b != null && String(a) === String(b));
    },
    ne(a, b) {
      return !jv.eq(a, b);
    },
    get(obj, key, fallback) {
      if (obj === null || obj === undefined) return fallback === undefined ? null : fallback;
      const val = obj[key];
      return val === undefined ? (fallback === undefined ? null : fallback) : val;
    },
    size(v) {
      if (Array.isArray(v)) return v.length;
      if (typeof v === 'string') return v.length;
      if (isMap(v)) return Object.keys(v).length;
      return 0;
    },
    len(v) {
      return jv.size(v);
    },
    isEmpty(v) {
      return jv.size(v) === 0;
    },
    upper(s) {
      return toStr(s).toUpperCase();
    },
    lower(s) {
      return toStr(s).toLowerCase();
    },
    trim(s) {
      return toStr(s).trim();
    },
    contains(haystack, needle) {
      if (Array.isArray(haystack)) return haystack.includes(needle);
      return toStr(haystack).includes(toStr(needle));
    },
    startsWith(s, prefix) {
      return toStr(s).startsWith(toStr(prefix));
    },
    endsWith(s, suffix) {
      return toStr(s).endsWith(toStr(suffix));
    },
    join(sep, list) {
      return Array.isArray(list) ? list.map((x) => (x == null ? '' : String(x))).join(toStr(sep)) : toStr(list);
    },
    split(s, sep) {
      return toStr(s).split(toStr(sep));
    },
    map(arr, fn) {
      return Array.isArray(arr) ? arr.map((v, i) => fn(v, i)) : [];
    },
    filter(arr, fn) {
      return Array.isArray(arr) ? arr.filter((v, i) => jv.truthy(fn(v, i))) : [];
    },
    find(arr, fn) {
      return Array.isArray(arr) ? (arr.find((v, i) => jv.truthy(fn(v, i))) ?? null) : null;
    },
    any(arr, fn) {
      return Array.isArray(arr) ? arr.some((v, i) => jv.truthy(fn(v, i))) : false;
    },
    count(arr, fn) {
      if (!Array.isArray(arr)) return 0;
      return fn ? arr.filter((v, i) => jv.truthy(fn(v, i))).length : arr.length;
    },
    sort(arr, cmp) {
      if (!Array.isArray(arr)) return [];
      const copy = arr.slice();
      return cmp ? copy.sort(cmp) : copy.sort((a, b) => toStr(a).localeCompare(toStr(b)));
    },
    reverse(arr) {
      return Array.isArray(arr) ? arr.slice().reverse() : Array.from(toStr(arr)).reverse().join('');
    },
    concat(arr, item) {
      const base = Array.isArray(arr) ? arr : [];
      return Array.isArray(item) ? base.concat(item) : base.concat([item]);
    },
    keys(m) {
      return isMap(m) ? Object.keys(m) : [];
    },
    values(m) {
      return isMap(m) ? Object.values(m) : [];
    },
    min(...args) {
      const flat = args.length === 1 && Array.isArray(args[0]) ? args[0] : args;
      return flat.length ? Math.min(...flat.map(toNum)) : null;
    },
    max(...args) {
      const flat = args.length === 1 && Array.isArray(args[0]) ? args[0] : args;
      return flat.length ? Math.max(...flat.map(toNum)) : null;
    },
    sum(arr, fn) {
      if (!Array.isArray(arr)) return 0;
      let acc = 0;
      for (let i = 0; i < arr.length; i++) acc += toNum(fn ? fn(arr[i], i) : arr[i]);
      return acc;
    },
    toInt(v) {
      return Math.trunc(toNum(v));
    },
    ceilDiv(a, b) {
      const d = Math.trunc(toNum(b));
      return d <= 0 ? 0 : Math.ceil(Math.trunc(toNum(a)) / d);
    },
    range(from, to) {
      const a = Math.trunc(toNum(from));
      const b = Math.trunc(toNum(to));
      const out = [];
      for (let i = a; i <= b; i++) out.push(i);
      return out;
    },
    slice(arr, from, to) {
      if (!Array.isArray(arr)) return [];
      const n = arr.length;
      const a = Math.max(0, Math.min(n, Math.trunc(toNum(from))));
      const b = to === undefined || to === null ? n : Math.max(a, Math.min(n, Math.trunc(toNum(to))));
      return arr.slice(a, b);
    },
    sortBy(arr, key, desc) {
      if (!Array.isArray(arr)) return [];
      const numeric = (v) => (typeof v === 'number' || (typeof v === 'string' && v.trim() !== '' && !Number.isNaN(Number(v))));
      const sign = desc === true ? -1 : 1;
      return arr.slice().sort((x, y) => {
        const a = x === null || x === undefined ? null : x[key];
        const b = y === null || y === undefined ? null : y[key];
        let c;
        if (numeric(a) && numeric(b)) c = Number(a) - Number(b);
        else {
          const sa = toStr(a).toLowerCase();
          const sb = toStr(b).toLowerCase();
          c = sa < sb ? -1 : (sa > sb ? 1 : 0);
        }
        return sign * (c < 0 ? -1 : (c > 0 ? 1 : 0));
      });
    },
    withKey(m, key, value) {
      const out = {};
      // Copied as own data properties: a "__proto__" key from data never replaces the map's prototype
      const put = (k, v) => Object.defineProperty(out, k, { value: v, writable: true, enumerable: true, configurable: true });
      if (isMap(m)) for (const k of Object.keys(m)) put(k, m[k]);
      put(toStr(key), value);
      return out;
    },
    fieldErrors(err) {
      // A failed validate(...) in a server function arrives as err.data.errors (field => message, or list of messages)
      const errs = err && err.data && err.data.errors;
      const out = {};
      if (!isMap(errs)) return out;
      for (const k of Object.keys(errs)) {
        const v = errs[k];
        out[k] = Array.isArray(v) ? (v.length ? v[0] : '') : v;
      }
      return out;
    },
    without(arr, item) {
      return Array.isArray(arr) ? arr.filter((v) => !jv.eq(v, item)) : [];
    },
    zIndex(layer, offset) {
      const base = { base: 0, dropdown: 1000, sticky: 1100, overlay: 1200, modal: 1300, popover: 1400, toast: 1500, tooltip: 1600 };
      return (base[toStr(layer || 'base')] ?? 0) + toNum(offset);
    },
    zIndexNext(layer) {
      const store = (global.__lynZ || (global.__lynZ = {}));
      const key = toStr(layer || 'modal');
      const cur = store[key] !== undefined ? store[key] : jv.zIndex(key, 0);
      const next = cur + 1;
      store[key] = next;
      return next;
    },
    zIndexRelease(layer, val) {
      const store = (global.__lynZ || (global.__lynZ = {}));
      const key = toStr(layer || 'modal');
      if (store[key] === val) store[key] = Math.max(jv.zIndex(key, 0), val - 1);
      return null;
    },
    is_allowed(permission) {
      const rawKey = toStr(permission).trim().toLowerCase();
      if (!rawKey) return false;
      const wanted = rawKey.split(/[|,]+/).map((s) => s.trim()).filter(Boolean);
      if (!wanted.length) return false;
      const grants = lynPermissions();
      for (let i = 0; i < wanted.length; i++) {
        const needle = wanted[i];
        for (let j = 0; j < grants.length; j++) {
          const g = toStr(grants[j]).trim().toLowerCase();
          if (!g) continue;
          if (g === '*' || g === needle) return true;
          if (g.endsWith('.*') && needle.startsWith(g.slice(0, -1))) return true;
          if (g.endsWith(':*') && needle.startsWith(g.slice(0, -1))) return true;
        }
      }
      return false;
    },
    isAllowed(permission) {
      return jv.is_allowed(permission);
    }
  };

  return jv;
});
