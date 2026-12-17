/*
 * Java-in-the-browser stdlib for lyn-java (.lynj).
 * Parsed by runtime/build.mjs into runtime/dist/java.json so pages ship ONLY the helpers they call.
 */
(({ php, global }) => {
  function isMap(v) {
    return v !== null && typeof v === 'object' && !Array.isArray(v);
  }
  function isPlainMap(v) {
    // A map as data: a plain object (JSON's, mapOf's). DOM elements, events, Dates, Sets... are not maps, whatever
    // their keys: they are compared by identity and passed through untouched
    if (!isMap(v)) return false;
    const proto = Object.getPrototypeOf(v);
    return proto === Object.prototype || proto === null;
  }
  function mapKeys(m) {
    // A map's keys in the order the server's LinkedHashMap has them (lyn.js keeps it: see ORDER there)
    return php.ownKeys ? php.ownKeys(m) : Object.keys(m);
  }
  function putKey(m, k, v) {
    // m[k] = v, a new key going last and a "__proto__" key from data staying data
    if (php.setKey) php.setKey(m, k, v);
    else Object.defineProperty(m, k, { value: v, writable: true, enumerable: true, configurable: true });
    return m;
  }
  function numStr(n) {
    // A number as Java's String.valueOf writes it. JSON gives the browser the same number for Java's 2 and 2.0,
    // so a whole number is written as an int; one no long can be (-0, past Long.MAX_VALUE) and any fraction are
    // written as Double.toString writes them: 0.5, 1.0E-4, 1.25E7, NaN, Infinity
    if (Number.isNaN(n)) return 'NaN';
    if (n === Infinity) return 'Infinity';
    if (n === -Infinity) return '-Infinity';
    if (Object.is(n, -0)) return '-0.0';
    const a = Math.abs(n);
    if (Number.isInteger(n) && a < 9223372036854775808) return String(n);
    if (a >= 1e-3 && a < 1e7) return String(n);
    const [m, e] = n.toExponential().split('e');
    return (m.includes('.') ? m : m + '.0') + 'E' + (e[0] === '+' ? e.slice(1) : e);
  }
  function javaString(v) {
    // String.valueOf(v): null is "null", a list [a, b], a map {k=v, k2=v2} (in its key order)
    if (v === null || v === undefined) return 'null';
    if (typeof v === 'number') return numStr(v);
    if (Array.isArray(v)) return '[' + v.map(javaString).join(', ') + ']';
    if (isPlainMap(v)) return '{' + mapKeys(v).map((k) => k + '=' + javaString(v[k])).join(', ') + '}';
    return String(v);
  }
  function zStore() {
    // Not just any value: an element with id="__lynZ" is window.__lynZ until something is assigned there
    const z = global.__lynZ;
    if (!z || Object.getPrototypeOf(z) !== Object.prototype) global.__lynZ = {};
    return global.__lynZ;
  }
  function toStr(v) {
    return v === null || v === undefined ? '' : javaString(v);
  }
  function javaTrim(s) {
    // String.trim(): the characters up to U+0020 (JavaScript's trim() takes Unicode spaces, and no control characters)
    return s.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '');
  }
  function parseDouble(v) {
    // Double.parseDouble(str(v)), or null when Java would throw: "1e3", " 2 ", "1.5d", "NaN" and "-Infinity" are
    // numbers; "0x10", "1_000", "" and "true" are not
    if (typeof v === 'number') return v;
    const s = javaTrim(toStr(v));
    if (!/^[+-]?(?:NaN|Infinity|(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?[fFdD]?)$/.test(s)) return null;
    return Number(s.replace(/[fFdD]$/, ''));
  }
  function toNum(v) {
    // num(v): Java's double for v, 0 for anything that isn't one
    const n = parseDouble(v);
    return n === null ? 0 : n;
  }
  function toIntValue(n) {
    // (int) n for a double: toward zero, NaN is 0, past int's range the nearest end
    if (Number.isNaN(n)) return 0;
    if (n >= 2147483647) return 2147483647;
    if (n <= -2147483648) return -2147483648;
    return Math.trunc(n) || 0;
  }
  function compareDouble(a, b) {
    // Double.compare(a, b): NaN after everything, -0.0 before 0.0
    if (a < b) return -1;
    if (a > b) return 1;
    const an = Number.isNaN(a);
    const bn = Number.isNaN(b);
    if (an || bn) return an === bn ? 0 : (an ? 1 : -1);
    return Object.is(a, b) ? 0 : (Object.is(a, -0) ? -1 : 1);
  }
  function compareStr(a, b) {
    // String.compareTo: by UTF-16 code unit, as JavaScript's < compares strings
    return a < b ? -1 : (a > b ? 1 : 0);
  }
  function holdsOther(v) {
    // Whether v is or holds an object that isn't data (an element, an event, a Date, a Set): its String.valueOf
    // ("[object HTMLDivElement]") says nothing about which one it is
    if (v === null || (typeof v !== 'object' && typeof v !== 'function')) return false;
    if (Array.isArray(v)) return v.some(holdsOther);
    if (!isPlainMap(v)) return true;
    for (const k of Object.keys(v)) if (holdsOther(v[k])) return true;
    return false;
  }
  function javaEquals(a, b) {
    // Objects.equals(a, b): lists item by item, maps by their entries (in any order)
    if (a === undefined) a = null;
    if (b === undefined) b = null;
    if (typeof a === 'number' && typeof b === 'number') return Object.is(a, b);
    if (a === b) return true;
    if (a === null || b === null || typeof a !== 'object' || typeof b !== 'object') return false;
    if (Array.isArray(a) || Array.isArray(b)) {
      if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false;
      for (let i = 0; i < a.length; i++) if (!javaEquals(a[i], b[i])) return false;
      return true;
    }
    if (!isPlainMap(a) || !isPlainMap(b)) return false;
    const ka = Object.keys(a);
    if (ka.length !== Object.keys(b).length) return false;
    for (const k of ka) {
      if (!Object.prototype.hasOwnProperty.call(b, k) || !javaEquals(a[k], b[k])) return false;
    }
    return true;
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
      // Objects.equals(a, b), or both non-null with the same String.valueOf. An object that isn't data (an element,
      // an event, a Date) is equal to itself only: two elements both print "[object HTMLDivElement]"
      if (javaEquals(a, b)) return true;
      if (holdsOther(a) || holdsOther(b)) return false;
      return a !== null && a !== undefined && b !== null && b !== undefined && javaString(a) === javaString(b);
    },
    ne(a, b) {
      return !jv.eq(a, b);
    },
    get(obj, key, fallback) {
      // As LynBase.get: a map's key (an own key only, never Object.prototype's), a list's index (a number only),
      // the fallback for a missing key, a null value and anything else
      const fb = fallback === undefined ? null : fallback;
      if (obj === null || obj === undefined || key === null || key === undefined) return fb;
      let val;
      if (Array.isArray(obj)) {
        if (typeof key !== 'number') return fb;
        const i = toIntValue(key);
        val = i >= 0 && i < obj.length ? obj[i] : null;
      } else if (isPlainMap(obj)) {
        const k = String(key);
        val = Object.prototype.hasOwnProperty.call(obj, k) ? obj[k] : null;
      } else if (isMap(obj)) {
        // Not data: URLSearchParams, FormData, a JS Map answer get(key); anything else is read as it is
        val = typeof obj.get === 'function' ? obj.get(key) : obj[key];
      } else {
        return fb;
      }
      return val === null || val === undefined ? fb : val;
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
      return javaTrim(toStr(s));
    },
    contains(haystack, needle) {
      if (Array.isArray(haystack)) return haystack.some((x) => javaEquals(x, needle)); // (List.contains: equals())
      return toStr(haystack).includes(toStr(needle));
    },
    startsWith(s, prefix) {
      return toStr(s).startsWith(toStr(prefix));
    },
    endsWith(s, suffix) {
      return toStr(s).endsWith(toStr(suffix));
    },
    join(sep, list) {
      return Array.isArray(list) ? list.map(toStr).join(toStr(sep)) : toStr(list);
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
      return cmp ? copy.sort(cmp) : copy.sort((a, b) => compareStr(toStr(a), toStr(b)));
    },
    reverse(arr) {
      return Array.isArray(arr) ? arr.slice().reverse() : Array.from(toStr(arr)).reverse().join('');
    },
    concat(arr, item) {
      const base = Array.isArray(arr) ? arr : [];
      return Array.isArray(item) ? base.concat(item) : base.concat([item]);
    },
    keys(m) {
      return isPlainMap(m) ? mapKeys(m) : [];
    },
    values(m) {
      return isPlainMap(m) ? mapKeys(m).map((k) => m[k]) : [];
    },
    key(k) {
      // A computed key of mapOf(...) / Map.of(...): the String.valueOf the server's map gets
      return javaString(k);
    },
    copyMap(m) {
      // new HashMap<>(m) / new LinkedHashMap<>(m): a copy with m's keys in their order (an object that isn't a map
      // as data, such as a Set, as it is)
      if (isMap(m) && !isPlainMap(m)) return m;
      if (php.copyMap) return php.copyMap(isPlainMap(m) ? m : {});
      const out = {};
      if (isPlainMap(m)) for (const k of mapKeys(m)) putKey(out, k, m[k]);
      return out;
    },
    sortedMap(m) {
      // new TreeMap<>(m): a copy with m's keys sorted, as String.compareTo sorts them
      if (isMap(m) && !isPlainMap(m)) return m;
      const out = {};
      if (isPlainMap(m)) for (const k of mapKeys(m).sort(compareStr)) putKey(out, k, m[k]);
      return out;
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
      return toIntValue(toNum(v));
    },
    ceilDiv(a, b) {
      const d = toIntValue(toNum(b));
      return d <= 0 ? 0 : toIntValue(Math.ceil(toIntValue(toNum(a)) / d));
    },
    range(from, to) {
      const a = toIntValue(toNum(from));
      const b = toIntValue(toNum(to));
      const out = [];
      for (let i = a; i <= b; i++) out.push(i);
      return out;
    },
    slice(arr, from, to) {
      if (!Array.isArray(arr)) return [];
      const n = arr.length;
      const a = Math.max(0, Math.min(n, toIntValue(toNum(from))));
      const b = to === undefined || to === null ? n : Math.max(a, Math.min(n, toIntValue(toNum(to))));
      return arr.slice(a, b);
    },
    sortBy(arr, key, desc) {
      if (!Array.isArray(arr)) return [];
      const numeric = (v) => typeof v === 'number' || (typeof v === 'string' && parseDouble(v) !== null);
      const sign = desc === true ? -1 : 1;
      return arr.slice().sort((x, y) => {
        const a = jv.get(x, key);
        const b = jv.get(y, key);
        const c = numeric(a) && numeric(b) ? compareDouble(toNum(a), toNum(b)) : compareStr(toStr(a).toLowerCase(), toStr(b).toLowerCase());
        return sign * c;
      });
    },
    withKey(m, key, value) {
      // A copy in m's key order, the key in its place or last when new (as LinkedHashMap.put), copied as own data
      // properties: a "__proto__" key from data never replaces the map's prototype
      const out = {};
      if (isPlainMap(m)) for (const k of mapKeys(m)) putKey(out, k, m[k]);
      putKey(out, toStr(key), value);
      return out;
    },
    fieldErrors(err) {
      // A failed validate(...) in a server function arrives as err.data.errors (field => message, or list of messages)
      const errs = err && err.data && err.data.errors;
      const out = {};
      if (!isPlainMap(errs)) return out;
      for (const k of mapKeys(errs)) {
        const v = errs[k];
        putKey(out, k, Array.isArray(v) ? (v.length ? v[0] : '') : v);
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
      const store = zStore();
      const key = toStr(layer || 'modal');
      const cur = store[key] !== undefined ? store[key] : jv.zIndex(key, 0);
      const next = cur + 1;
      store[key] = next;
      return next;
    },
    zIndexRelease(layer, val) {
      const store = zStore();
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
