/* OhMyMusic LX 2.0 host adapter. */
"use strict";

(() => {
    const info = globalThis.__ohmy_script_info;
    const http = globalThis.__ohmy_host_http;
    const abort = globalThis.__ohmy_host_abort;
    const delay = globalThis.__ohmy_host_delay;
    const cancelTimer = globalThis.__ohmy_host_cancel_timer;
    const crypto = globalThis.__ohmy_host_crypto;
    for (const name of [
        "__ohmy_script_info", "__ohmy_host_http", "__ohmy_host_abort",
        "__ohmy_host_delay", "__ohmy_host_cancel_timer", "__ohmy_host_crypto",
    ]) delete globalThis[name];

    const parse = JSON.parse;
    const stringify = JSON.stringify;
    const events = Object.freeze({ inited: "inited", request: "request", updateAlert: "updateAlert" });
    const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    const maxBuffer = 131072;
    let handler;
    let scriptInit;
    let update;
    let nextRequest = 0;
    let nextTimer = 0;
    let operationRequests = 0;
    let operationTimers = 0;
    const timers = new Map();
    const requests = new Map();

    function checkedSize(size) {
        if (size > maxBuffer) throw new TypeError("Oversized buffer");
    }

    function bufferBytes(input, copy = false) {
        if (Array.isArray(input) || (ArrayBuffer.isView(input) && !(input instanceof Uint8Array) && "length" in input)) {
            const length = input.length;
            checkedSize(length);
            const bytes = new Uint8Array(length);
            bytes.set(input);
            return bytes;
        }
        const bytes = ArrayBuffer.isView(input) ? new Uint8Array(input.buffer, input.byteOffset, input.byteLength) :
            input instanceof ArrayBuffer ? new Uint8Array(input) : null;
        if (!bytes) throw new TypeError("Invalid buffer");
        checkedSize(bytes.length);
        return copy ? bytes.slice() : bytes;
    }

    function base64Encode(input) {
        const bytes = bufferBytes(input);
        let result = "";
        for (let i = 0; i < bytes.length; i += 3) {
            const a = bytes[i];
            const b = bytes[i + 1] ?? 0;
            const c = bytes[i + 2] ?? 0;
            result += alphabet[a >> 2] + alphabet[((a & 3) << 4) | (b >> 4)] +
                (i + 1 < bytes.length ? alphabet[((b & 15) << 2) | (c >> 6)] : "=") +
                (i + 2 < bytes.length ? alphabet[c & 63] : "=");
        }
        return result;
    }

    function base64Decode(value) {
        const input = value.replace(/\s/g, "").replace(/-/g, "+").replace(/_/g, "/").replace(/=+$/, "");
        if (input.length > Math.ceil(maxBuffer * 4 / 3)) throw new TypeError("Oversized buffer");
        if (input.length % 4 === 1 || /[^A-Za-z0-9+/]/.test(input)) throw new TypeError("Invalid base64");
        const bytes = new Uint8Array(Math.floor(input.length * 6 / 8));
        let previous = 0;
        let bits = 0;
        let offset = 0;
        for (const character of input) {
            previous = (previous << 6) | alphabet.indexOf(character);
            bits += 6;
            if (bits >= 8) {
                bytes[offset++] = previous >> (bits - 8);
                bits -= 8;
            }
        }
        return bytes;
    }

    function callTool(tool, values) {
        return crypto(stringify({ tool, ...values }));
    }

    function encodeCodeUnits(input, width) {
        checkedSize(input.length * width);
        const bytes = new Uint8Array(input.length * width);
        for (let i = 0; i < input.length; i++) {
            const unit = input.charCodeAt(i);
            bytes[i * width] = unit;
            if (width === 2) bytes[i * width + 1] = unit >>> 8;
        }
        return bytes;
    }

    function from(input, encodingOrOffset, length) {
        if (input instanceof ArrayBuffer) {
            const slice = new Uint8Array(input, encodingOrOffset, length);
            checkedSize(slice.length);
            return slice;
        }
        if (typeof input !== "string") return bufferBytes(input, true);
        switch (String(encodingOrOffset ?? "utf8").toLowerCase()) {
            case "base64":
            case "base64url": return base64Decode(input);
            case "hex": {
                const matches = input.match(/^(?:[0-9a-f]{2})*/i)[0];
                checkedSize(matches.length / 2);
                return Uint8Array.from(matches.match(/../g) || [], pair => parseInt(pair, 16));
            }
            case "utf-8":
            case "utf8": return base64Decode(callTool("utf8Encode", { input }));
            case "ascii":
            case "latin1":
            case "binary": return encodeCodeUnits(input, 1);
            case "ucs2":
            case "ucs-2":
            case "utf16le":
            case "utf-16le": return encodeCodeUnits(input, 2);
            default: throw new TypeError("Unsupported buffer encoding");
        }
    }

    function bufToString(input, encoding = "utf8") {
        const bytes = bufferBytes(input);
        switch (String(encoding).toLowerCase()) {
            case "base64": return base64Encode(bytes);
            case "base64url": return base64Encode(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
            case "hex": return Array.from(bytes, byte => byte.toString(16).padStart(2, "0")).join("");
            case "utf8":
            case "utf-8": return callTool("utf8Decode", { input: base64Encode(bytes) });
            case "ascii": return Array.from(bytes, byte => String.fromCharCode(byte & 127)).join("");
            case "latin1": return Array.from(bytes, byte => String.fromCharCode(byte)).join("");
            // LX scripts in the mobile environment expect the bytes back for "binary".
            case "binary": return Array.isArray(input) || ArrayBuffer.isView(input) ? input : bytes;
            case "ucs2":
            case "ucs-2":
            case "utf16le":
            case "utf-16le": {
                let result = "";
                for (let i = 0; i + 1 < bytes.length; i += 2) {
                    result += String.fromCharCode(bytes[i] | (bytes[i + 1] << 8));
                }
                return result;
            }
            default: throw new TypeError("Unsupported buffer encoding");
        }
    }

    function asBytes(value) {
        return base64Encode(typeof value === "string" ? from(value) : value);
    }

    function isBinary(value) {
        return value instanceof ArrayBuffer || ArrayBuffer.isView(value);
    }

    function binaryPayload(value) {
        return { __ohmyBinary: true, data: base64Encode(bufferBytes(value)) };
    }

    function serializeOptions(options) {
        const input = options && typeof options === "object" ? options : {};
        const result = {};
        for (const name of Object.keys(input)) {
            const value = input[name];
            if (name === "body" && isBinary(value)) {
                result.body = binaryPayload(value);
            } else if (name === "formData" && value && typeof value === "object") {
                const form = {};
                for (const field of Object.keys(value)) {
                    const part = value[field];
                    if (isBinary(part)) {
                        form[field] = binaryPayload(part);
                    } else if (part && typeof part === "object" && isBinary(part.data)) {
                        const copy = {};
                        for (const key of Object.keys(part)) {
                            copy[key] = key === "data" ? base64Encode(bufferBytes(part.data)) : part[key];
                        }
                        copy.__ohmyBinary = true;
                        form[field] = copy;
                    } else {
                        form[field] = part;
                    }
                }
                result.formData = form;
            } else {
                result[name] = value;
            }
        }
        return result;
    }

    const utils = Object.freeze({
        buffer: Object.freeze({ from, bufToString }),
        crypto: Object.freeze({
            md5: input => callTool("md5", { input: String(input) }),
            randomBytes: size => base64Decode(callTool("random", { size })),
            aesEncrypt: (input, mode, key, iv) => base64Decode(callTool("aes", {
                input: asBytes(input), mode, key: asBytes(key), iv: iv == null ? "" : asBytes(iv),
            })),
            rsaEncrypt: (input, key) => base64Decode(callTool("rsa", { input: asBytes(input), key })),
        }),
        zlib: Object.freeze({
            inflate: async input => base64Decode(callTool("inflate", { input: asBytes(input) })),
            deflate: async input => base64Decode(callTool("deflate", { input: asBytes(input) })),
        }),
    });

    function request(url, options, callback) {
        if (typeof options === "function") {
            callback = options;
            options = {};
        }
        if (typeof callback !== "function") throw new TypeError("A request callback is required");
        if (requests.size >= 4 || operationRequests >= 24) throw new Error("Source HTTP request limit reached");
        operationRequests++;
        const id = String(++nextRequest);
        const payload = stringify({ id, url, options: serializeOptions(options) });
        requests.set(id, callback);
        http(payload).then(raw => {
            if (!requests.delete(id)) return;
            const result = parse(raw);
            if (result.error) {
                callback(new Error(result.error), null, null);
                return;
            }
            const response = result.response;
            const rawContent = response.content;
            let body;
            if (response.binary) body = base64Decode(rawContent);
            else {
                try { body = parse(rawContent); }
                catch (_) { body = rawContent; }
            }
            const resp = {
                statusCode: response.statusCode,
                statusMessage: response.statusMessage,
                headers: response.headers,
                body,
                url: response.url,
                ok: response.ok,
            };
            callback(null, resp, body);
        }, error => {
            if (requests.delete(id)) callback(new Error(String(error)), null, null);
        });
        return () => {
            if (requests.delete(id)) abort(id);
        };
    }

    function setTimer(callback, milliseconds = 0, ...args) {
        if (typeof callback !== "function") throw new TypeError("A timer callback is required");
        if (timers.size >= 32 || operationTimers >= 128) throw new Error("Source timer limit reached");
        operationTimers++;
        const id = ++nextTimer;
        timers.set(id, callback);
        delay(String(id), Math.min(10000, Math.max(0, Number(milliseconds) || 0))).then(() => {
            if (timers.delete(id)) callback(...args);
        });
        return id;
    }

    function clearTimer(id) {
        if (timers.delete(id)) cancelTimer(String(id));
    }

    const lx = Object.freeze({
        version: "2.0.0",
        env: "mobile",
        currentScriptInfo: Object.freeze(info),
        EVENT_NAMES: events,
        utils,
        request,
        on: async (event, callback) => {
            if (event !== events.request || typeof callback !== "function") throw new TypeError("Invalid LX event handler");
            handler = callback;
        },
        send: async (event, data) => {
            if (event === events.inited && !scriptInit && data && data.sources) {
                scriptInit = stringify(data.sources);
            } else if (event === events.updateAlert && !update && data && typeof data.log === "string") {
                update = { log: data.log.slice(0, 1024), updateUrl: typeof data.updateUrl === "string" ? data.updateUrl.slice(0, 1024) : "" };
            } else throw new TypeError("Invalid or repeated LX event");
        },
    });
    Object.defineProperties(globalThis, {
        lx: { value: lx },
        setTimeout: { value: setTimer },
        clearTimeout: { value: clearTimer },
        __ohmy_initialize: {
            value() {
                if (!scriptInit) throw new Error("The script did not send the inited event");
                if (!handler) throw new Error("The script did not register the request event");
                return stringify({ sources: parse(scriptInit), update });
            },
        },
        __ohmy_finish_operation: {
            value() {
                const pendingRequests = [...requests.keys()];
                requests.clear();
                for (const id of pendingRequests) abort(id);
                for (const id of timers.keys()) clearTimer(id);
                operationRequests = 0;
                operationTimers = 0;
            },
        },
        __ohmy_resolve: {
            value: async payload => {
                const url = await handler.call(lx, parse(payload));
                if (typeof url !== "string" || url.length > 2048 || !/^https?:\/\//i.test(url)) {
                    throw new Error("Source did not return an HTTP or HTTPS playback URL");
                }
                return url;
            },
        },
    });
})();
