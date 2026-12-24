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
  function naturalCompare(a, b) {
    // sort(list) and a TreeSet: numbers first, in numeric order, then everything else as text (String.compareTo)
    const an = typeof a === 'number';
    const bn = typeof b === 'number';
    if (an && bn) return compareDouble(a, b);
    if (an !== bn) return an ? -1 : 1;
    return compareStr(toStr(a), toStr(b));
  }
  function javaError(type, message) {
    // An Error that knows the Java exception type it stands for: catch clauses for other types let it through
    const err = new Error(message === undefined || message === null ? '' : toStr(message));
    err.javaType = type;
    err.name = type;
    return err;
  }
  function excIs(type, want) {
    // Whether the Java exception type `type` is `want` or one of its subclasses
    const parents = {
      Exception: 'Throwable', Error: 'Throwable', RuntimeException: 'Exception',
      IllegalArgumentException: 'RuntimeException', IllegalStateException: 'RuntimeException',
      NumberFormatException: 'IllegalArgumentException', NullPointerException: 'RuntimeException',
      ArithmeticException: 'RuntimeException', ClassCastException: 'RuntimeException',
      IndexOutOfBoundsException: 'RuntimeException', ArrayIndexOutOfBoundsException: 'IndexOutOfBoundsException',
      StringIndexOutOfBoundsException: 'IndexOutOfBoundsException', NegativeArraySizeException: 'RuntimeException',
      UnsupportedOperationException: 'RuntimeException', NoSuchElementException: 'RuntimeException',
      ConcurrentModificationException: 'RuntimeException'
    };
    for (let t = type, n = 0; t && n < 20; n++) {
      if (t === want) return true;
      if (t === 'Throwable') return false;
      t = parents[t] || (/Error$/.test(t) ? 'Error' : 'RuntimeException');
    }
    return false;
  }
  function charOf(c) {
    // A Java char in the browser is a one-character string; an int code point also works
    return typeof c === 'number' ? String.fromCharCode(c) : toStr(c);
  }
  function stringIndex(s, i, len) {
    if (typeof i !== 'number' || i < 0 || i > len) {
      throw javaError('StringIndexOutOfBoundsException', 'index ' + i + ', length ' + s.length);
    }
    return i;
  }
  function javaSplit(s, regex, limit) {
    // String.split(regex[, limit]): a regex, trailing empty strings dropped (limit 0), no leading empty one for a
    // zero-width match at the start
    const lim = limit === undefined || limit === null ? 0 : limit;
    if (s === '') return [''];
    const rx = new RegExp(toStr(regex), 'g');
    const out = [];
    let last = 0;
    let m;
    while ((m = rx.exec(s)) !== null) {
      if (m[0] === '') {
        if (m.index >= s.length) break;
        if (m.index === 0) { rx.lastIndex++; continue; }
      }
      if (lim > 0 && out.length === lim - 1) break;
      out.push(s.slice(last, m.index));
      last = m.index + m[0].length;
      if (m[0] === '') rx.lastIndex++;
    }
    out.push(s.slice(last));
    if (lim === 0) while (out.length && out[out.length - 1] === '') out.pop();
    return out;
  }
  function replaceLiteral(s, from, to) {
    // String.replace(CharSequence, CharSequence): every occurrence, the replacement taken literally
    if (from === '') {
      let out = to;
      for (const ch of s.split('')) out += ch + to;
      return out;
    }
    return s.split(from).join(to);
  }
  function javaReplacement(r) {
    // Java's replacement syntax ($1, \$ for a dollar) in JavaScript's ($1, $$ for a dollar)
    return toStr(r).replace(/\\(.)|\$(\d+)|\$/g, (m, esc, n) => (esc !== undefined ? (esc === '$' ? '$$' : esc) : (n !== undefined ? '$' + n : '$$')));
  }
  function stringCall(r, m, a) {
    switch (m) {
      case 'length': return r.length;
      case 'isEmpty': return r.length === 0;
      case 'contains': return r.includes(toStr(a[0]));
      case 'indexOf': return r.indexOf(charOf(a[0]), a[1]);
      case 'lastIndexOf': return a.length > 1 ? r.lastIndexOf(charOf(a[0]), a[1]) : r.lastIndexOf(charOf(a[0]));
      case 'charAt': {
        if (typeof a[0] !== 'number' || a[0] < 0 || a[0] >= r.length) {
          throw javaError('StringIndexOutOfBoundsException', 'index ' + a[0] + ', length ' + r.length);
        }
        return r[a[0]];
      }
      case 'substring': {
        const from = stringIndex(r, a[0], r.length);
        const to = a.length > 1 ? stringIndex(r, a[1], r.length) : r.length;
        if (to < from) throw javaError('StringIndexOutOfBoundsException', 'begin ' + from + ', end ' + to + ', length ' + r.length);
        return r.substring(from, to);
      }
      case 'trim': return javaTrim(r);
      case 'strip': return r.trim();
      case 'isBlank': return r.trim() === '';
      case 'replace': return replaceLiteral(r, charOf(a[0]), charOf(a[1]));
      case 'replaceAll': return r.replace(new RegExp(toStr(a[0]), 'g'), javaReplacement(a[1]));
      case 'replaceFirst': return r.replace(new RegExp(toStr(a[0])), javaReplacement(a[1]));
      case 'matches': return new RegExp('^(?:' + toStr(a[0]) + ')$').test(r);
      case 'split': return javaSplit(r, a[0], a[1]);
      case 'toCharArray': return r.split('');
      case 'equalsIgnoreCase': return a[0] !== null && a[0] !== undefined && r.toLowerCase() === toStr(a[0]).toLowerCase();
      case 'compareTo':
      case 'compareToIgnoreCase': {
        // String.compareTo: the difference of the first chars that differ, else of the lengths
        const x = m === 'compareTo' ? r : r.toLowerCase();
        const y = m === 'compareTo' ? toStr(a[0]) : toStr(a[0]).toLowerCase();
        const n = Math.min(x.length, y.length);
        for (let i = 0; i < n; i++) if (x.charCodeAt(i) !== y.charCodeAt(i)) return x.charCodeAt(i) - y.charCodeAt(i);
        return x.length - y.length;
      }
      case 'concat': return r + toStr(a[0]);
      case 'toString': return r;
      case 'hashCode': {
        let h = 0;
        for (let i = 0; i < r.length; i++) h = (Math.imul(31, h) + r.charCodeAt(i)) | 0;
        return h;
      }
      default: return undefined;
    }
  }
  function listCall(r, m, a) {
    const at = (i, size) => {
      if (typeof i !== 'number' || i < 0 || i >= size) throw javaError('IndexOutOfBoundsException', 'Index ' + i + ' out of bounds for length ' + r.length);
      return i;
    };
    switch (m) {
      case 'contains': return r.some((x) => javaEquals(x, a[0]));
      case 'indexOf': return r.findIndex((x) => javaEquals(x, a[0]));
      case 'lastIndexOf': { for (let i = r.length - 1; i >= 0; i--) if (javaEquals(r[i], a[0])) return i; return -1; }
      case 'add':
        if (a.length > 1) { r.splice(at(a[0], r.length + 1), 0, a[1]); return undefined; }
        r.push(a[0]);
        return true;
      case 'addAll':
        if (a.length > 1) { r.splice(at(a[0], r.length + 1), 0, ...(a[1] || [])); return true; }
        r.push(...(a[0] || []));
        return true;
      case 'remove': {
        // remove(int index) for a number, remove(Object) for anything else (as Java picks for an int and an Object)
        if (typeof a[0] === 'number') return r.splice(at(a[0], r.length), 1)[0];
        const i = r.findIndex((x) => javaEquals(x, a[0]));
        if (i >= 0) r.splice(i, 1);
        return i >= 0;
      }
      case 'removeIf': {
        let removed = false;
        for (let i = r.length - 1; i >= 0; i--) if (a[0](r[i])) { r.splice(i, 1); removed = true; }
        return removed;
      }
      case 'set': { const old = r[at(a[0], r.length)]; r[a[0]] = a[1]; return old; }
      case 'clear': r.length = 0; return undefined;
      case 'subList': {
        if (a[0] < 0 || a[1] > r.length || a[0] > a[1]) throw javaError('IndexOutOfBoundsException', 'fromIndex ' + a[0] + ', toIndex ' + a[1] + ', size ' + r.length);
        return r.slice(a[0], a[1]);
      }
      case 'sort': r.sort(a[0] ? a[0] : naturalCompare); return undefined;
      case 'forEach': r.forEach((x) => a[0](x)); return undefined;
      case 'toString': return javaString(r);
      case 'length': return undefined;
      default: return undefined;
    }
  }
  function mapCall(r, m, a) {
    const k = a.length ? javaString(a[0]) : '';
    const has = Object.prototype.hasOwnProperty.call(r, k);
    switch (m) {
      case 'containsKey': return has;
      case 'containsValue': return mapKeys(r).some((x) => javaEquals(r[x], a[0]));
      case 'getOrDefault': return has ? r[k] : a[1];
      case 'put': { const old = has ? r[k] : null; putKey(r, k, a[1]); return old; }
      case 'putIfAbsent': { if (has && r[k] !== null && r[k] !== undefined) return r[k]; putKey(r, k, a[1]); return null; }
      case 'putAll': { if (isPlainMap(a[0])) for (const x of mapKeys(a[0])) putKey(r, x, a[0][x]); return undefined; }
      case 'remove': {
        const old = has ? r[k] : null;
        if (has) { if (php.delKey) php.delKey(r, k); else delete r[k]; }
        return old;
      }
      case 'clear': for (const x of mapKeys(r)) { if (php.delKey) php.delKey(r, x); else delete r[x]; } return undefined;
      case 'keySet': return mapKeys(r).slice();
      case 'values': return mapKeys(r).map((x) => r[x]);
      case 'entrySet': return mapKeys(r).map((x) => ({ getKey: () => x, getValue: () => r[x], setValue: (v) => { const o = r[x]; putKey(r, x, v); return o; } }));
      case 'forEach': for (const x of mapKeys(r)) a[0](x, r[x]); return undefined;
      case 'toString': return javaString(r);
      default: return undefined;
    }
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
      // A sorted copy: by cmp, else numbers in numeric order before the rest as text (as LynBase.sort)
      if (!Array.isArray(arr)) return [];
      const copy = arr.slice();
      return cmp ? copy.sort(cmp) : copy.sort(naturalCompare);
    },
    reverse(arr) {
      return Array.isArray(arr) ? arr.slice().reverse() : Array.from(toStr(arr)).reverse().join('');
    },
    concat(arr, item) {
      // A copy with item appended as one element, a list too (List.add, as on the server)
      const base = Array.isArray(arr) ? arr : [];
      return base.concat([item]);
    },
    exc(type, message) {
      // new IllegalStateException(msg) and the other Java exceptions: an Error with the message and the Java type
      return javaError(type, message);
    },
    caught(err, types) {
      // Whether a catch clause for types takes err: by Java type for an exception browser code threw, and any clause
      // for an error the browser raised itself (a TypeError, a failed server call), which has no Java type
      const t = err && err.javaType;
      if (!t) return true;
      return types.some((want) => excIs(t, want));
    },
    type(name) {
      // x instanceof T, for the Java types data has in the browser
      const test = (v) => {
        switch (name) {
          case 'Object': return v !== null && v !== undefined;
          case 'String': case 'CharSequence': return typeof v === 'string';
          case 'Character': return typeof v === 'string' && v.length === 1;
          case 'Number': case 'Double': case 'Float': return typeof v === 'number';
          case 'Integer': case 'Long': case 'Short': case 'Byte': return typeof v === 'number' && Number.isInteger(v);
          case 'Boolean': return typeof v === 'boolean';
          case 'List': case 'ArrayList': case 'LinkedList': case 'Collection': case 'Iterable':
          case 'Set': case 'HashSet': case 'LinkedHashSet': case 'TreeSet': return Array.isArray(v);
          case 'Map': case 'HashMap': case 'LinkedHashMap': case 'TreeMap': return isPlainMap(v);
          default: return v instanceof Error && (!v.javaType ? (name === 'Throwable' || name === 'Exception' || name === 'RuntimeException') : excIs(v.javaType, name));
        }
      };
      return { [Symbol.hasInstance]: test };
    },
    cast(v, type) {
      // (int) x, (long) x, (char) x, (double) x ...: as Java converts; a char is a one-character string here
      if (type === 'char') {
        if (typeof v === 'string') return v;
        return String.fromCharCode(toIntValue(toNum(v)) & 0xffff);
      }
      const n = typeof v === 'string' && v.length === 1 ? v.charCodeAt(0) : (typeof v === 'number' ? v : toNum(v));
      switch (type) {
        case 'int': return toIntValue(n);
        case 'long': return Number.isNaN(n) ? 0 : Math.max(-9223372036854775808, Math.min(9223372036854775807, Math.trunc(n))) || 0;
        case 'short': return (toIntValue(n) << 16) >> 16;
        case 'byte': return (toIntValue(n) << 24) >> 24;
        default: return n;
      }
    },
    call(r, m, ...a) {
      // r.m(...a) for a Java method: the Java behaviour for strings, lists, maps, numbers and booleans, the object's
      // own method for anything else (an element's classList.add, a URLSearchParams.set)
      if (r === null || r === undefined) {
        throw javaError('NullPointerException', 'Cannot invoke "' + m + '()" because the value is null');
      }
      let out;
      if (typeof r === 'string') out = stringCall(r, m, a);
      else if (Array.isArray(r)) out = listCall(r, m, a);
      else if (isPlainMap(r)) out = mapCall(r, m, a);
      else if (typeof r === 'number') {
        if (m === 'intValue') return toIntValue(r);
        if (m === 'longValue') return Math.trunc(r) || 0;
        if (m === 'doubleValue' || m === 'floatValue') return r;
        if (m === 'toString') return numStr(r);
        if (m === 'compareTo') return compareDouble(r, toNum(a[0]));
      } else if (typeof r === 'boolean') {
        if (m === 'booleanValue') return r;
        if (m === 'toString') return String(r);
        if (m === 'compareTo') return r === a[0] ? 0 : (r ? 1 : -1);
      }
      // (the methods of a list or a map that give nothing back; a map has no add: that is the error below)
      const nothing = Array.isArray(r) ? ['add', 'clear', 'sort', 'forEach'] : isPlainMap(r) ? ['clear', 'forEach', 'putAll'] : [];
      if (out !== undefined || nothing.includes(m)) {
        return out === undefined ? null : out;
      }
      const f = r[m];
      if (typeof f !== 'function') throw new TypeError(m + '() is not a method of ' + javaString(r));
      return f.apply(r, a);
    },
    parseInt(v, radix, kind) {
      // Integer.parseInt / Long.parseLong ...: digits only (an optional sign), in range, or a NumberFormatException
      if (typeof v === 'number') return v;
      if (v === null || v === undefined) throw javaError('NumberFormatException', 'Cannot parse null string: null');
      const s = toStr(v);
      const base = radix === undefined || radix === null ? 10 : radix;
      const digits = '0123456789abcdefghijklmnopqrstuvwxyz'.slice(0, base);
      const body = s.replace(/^[+-]/, '');
      const fail = () => javaError('NumberFormatException', 'For input string: "' + s + '"' + (base === 10 ? '' : ' under radix ' + base));
      if (body === '' || [...body.toLowerCase()].some((ch) => !digits.includes(ch))) throw fail();
      const n = parseInt(s, base);
      const range = { int: 2147483648, long: 9223372036854775808, short: 32768, byte: 128 }[kind || 'int'];
      if (n >= range || n < -range) throw fail();
      return n;
    },
    parseDouble(v) {
      // Double.parseDouble: Java's number syntax, or a NumberFormatException
      if (typeof v === 'number') return v;
      if (v === null || v === undefined) throw javaError('NullPointerException', 'Cannot parse null');
      const n = parseDouble(v);
      if (n === null) throw javaError('NumberFormatException', toStr(v).trim() === '' ? 'empty String' : 'For input string: "' + toStr(v) + '"');
      return n;
    },
    compare(a, b) {
      // Integer.compare, Double.compare, Character.compare, Boolean.compare
      if (typeof a === 'boolean' && typeof b === 'boolean') return a === b ? 0 : (a ? 1 : -1);
      if (typeof a === 'string' && typeof b === 'string') return a.charCodeAt(0) - b.charCodeAt(0);
      return compareDouble(toNum(a), toNum(b));
    },
    character(test, c) {
      // Character.isDigit(c) and the other Character tests (Unicode categories, as Java has them)
      const ch = charOf(c);
      switch (test) {
        case 'isDigit': return /^\p{Nd}$/u.test(ch);
        case 'isLetter': return /^\p{L}$/u.test(ch);
        case 'isLetterOrDigit': return /^[\p{L}\p{Nd}]$/u.test(ch);
        case 'isAlphabetic': return /^\p{Alphabetic}$/u.test(ch);
        case 'isWhitespace': return /^[\t\n\u000B\f\r\u001C-\u001F]$/.test(ch) || (/^[\p{Zs}\u2028\u2029]$/u.test(ch) && !/^[\u00A0\u2007\u202F]$/.test(ch));
        case 'isSpaceChar': return /^[\p{Zs}\u2028\u2029]$/u.test(ch);
        case 'isUpperCase': return /^\p{Lu}$/u.test(ch);
        case 'isLowerCase': return /^\p{Ll}$/u.test(ch);
        case 'toUpperCase':
        case 'toLowerCase': {
          const mapped = test === 'toUpperCase' ? ch.toUpperCase() : ch.toLowerCase();
          const one = mapped.length === 1 ? mapped : ch; // one char maps to one char (Java keeps a sharp s as it is)
          return typeof c === 'number' ? one.charCodeAt(0) : one;
        }
        default: return false;
      }
    },
    round(x) {
      // Math.round: half up, NaN is 0
      const n = Math.round(toNum(x));
      return Number.isNaN(n) ? 0 : (n || 0);
    },
    floorDiv(a, b) {
      if (b === 0) throw javaError('ArithmeticException', '/ by zero');
      return Math.floor(a / b);
    },
    floorMod(a, b) {
      if (b === 0) throw javaError('ArithmeticException', '/ by zero');
      return ((a % b) + b) % b;
    },
    newArray(n, fill) {
      // new int[n], new String[n]: n elements, 0 / false / null
      if (n < 0) throw javaError('NegativeArraySizeException', String(n));
      return new Array(toIntValue(toNum(n))).fill(fill);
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
