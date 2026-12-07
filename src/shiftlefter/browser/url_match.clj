(ns shiftlefter.browser.url-match
  "URL comparison for the location-assertion frames (sl-q81m).

   Two ruled match modes:

   - `region-match` — the `should be on` frame. Path identifies REGION, query
     identifies STATE: compare normalized PATH + FRAGMENT, strip the query,
     ignore scheme/host entirely (host-aware assertion is the named-base-urls
     future bead). Trailing slashes are normalized; fragment is kept so
     hash-routing SPAs get region assertions.
   - `exact-match` — the `should be on exactly` frame. STRUCTURAL exactness,
     not byte equality: the expectation must be a full URL (scheme + host);
     scheme/authority and path and fragment compare exact, and the query
     compares as an ordered multimap — cross-key order insignificant
     (?a=1&b=2 == ?b=2&a=1), duplicate-key value order significant
     (?a=1&a=2 != ?a=2&a=1).

   Deferral valve (ruled): percent-encoding normalization, scheme/host case
   rules, and byte-exact matching are NOT handled here — components are
   compared as raw strings (java.net.URI raw accessors, no decoding). Exotic
   needs go to a custom step assertion or a petition for a third frame.

   One exception, for parsing only (sl-u4nl): before java.net.URI reads an
   address, the few characters WHATWG leaves raw and URI refuses are
   percent-encoded (`escape-for-uri`), on BOTH sides of every comparison.
   The consequence: a raw `|` and its own `%7C` now compare equal, as do a
   stray `%` and `%25`. Nothing else is normalized, and nothing is decoded
   (`%41` is not `A`). An address still unparseable after that is an
   `:unparseable` mismatch; an opaque one (about:blank) is `:opaque`, on no
   region.

   Both match fns are pure: nil on match, else a mismatch map
   `{:reason ... :message ... :expected ... :actual ...}` the stepdefs turn
   into a retryable assertion failure."
  (:require [clojure.spec.alpha :as s]
            [clojure.string :as str])
  (:import [java.net URI URISyntaxException]))

;; -----------------------------------------------------------------------------
;; Specs
;; -----------------------------------------------------------------------------

(s/def ::scheme (s/nilable string?))
(s/def ::authority (s/nilable string?))
(s/def ::path (s/nilable string?))
(s/def ::query (s/nilable string?))
(s/def ::fragment (s/nilable string?))
(s/def ::parts (s/keys :req-un [::scheme ::authority ::path ::query ::fragment]))

(s/def ::reason keyword?)
(s/def ::message string?)
(s/def ::mismatch (s/keys :req-un [::reason ::message]))

;; -----------------------------------------------------------------------------
;; Parsing & normalization
;; -----------------------------------------------------------------------------

;; sl-u4nl (Chair 11-22): the address a browser reports is already parsed
;; and serialized by the WHATWG URL Standard, which leaves a few characters
;; raw that java.net.URI (RFC 2396) refuses. Before URI sees an address,
;; exactly those are percent-encoded, per component, and nothing else.
;;
;; From the WHATWG URL Standard (Living Standard, last updated 19 November
;; 2026), §1.3 "Percent-encoded bytes" and §4.4 "URL parsing":
;; - path state step 2.3 encodes with the path percent-encode set: "the
;;   query percent-encode set and U+003F (?), U+005E (^), U+0060 (`),
;;   U+007B ({), and U+007D (})"; a special URL's U+005C (\) is a path
;;   separator (step 1.1), never left in the path;
;; - query state step 2.1 encodes a special URL's query with the
;;   special-query percent-encode set: "the query percent-encode set and
;;   U+0027 (')", the query set being "the C0 control percent-encode set and
;;   U+0020 SPACE, U+0022 (\"), U+0023 (#), U+003C (<), and U+003E (>)";
;; - fragment state step 1.3 encodes with the fragment percent-encode set:
;;   "the C0 control percent-encode set and U+0020 SPACE, U+0022 (\"),
;;   U+003C (<), U+003E (>), and U+0060 (`)" — a second # stays raw;
;; - the C0 control set covers "all code points greater than U+007E (~)",
;;   so non-ASCII is always encoded;
;; - a U+0025 (%) not followed by two ASCII hex digits is only a validation
;;   error (path state 2.2, query state 3.2, fragment state 1.2), kept raw.
;;
;; What java.net.URI rejects among printable ASCII was MEASURED (this JDK,
;; 11-22; url-match-test pins it): path " % < > [ \ ] ^ ` { | }, query
;; " % < > \ ^ ` { | }, fragment # % < > \ ^ ` { | } — a % only when it
;; does not start a valid %XX. The sets below are the intersection: left
;; raw by WHATWG, refused by URI — plus, in a path, `^` and `\` (sl-ryjr):
;; `^` joined WHATWG's path set only in 2024, so a browser built before it
;; reports it raw, and `\` is a separator only in a SPECIAL path
;; (`app://h/a\b` keeps it).

(def uri-rejected-raw
  "Per component, the characters a WHATWG-serialized address may carry raw
   that java.net.URI refuses (see the comment above). A `%` not starting a
   valid `%XX` is handled apart (`escape-for-uri`)."
  {:path     #{\[ \\ \] \^ \|}
   :query    #{\\ \^ \` \{ \| \}}
   :fragment #{\# \\ \^ \{ \| \}}})

(defn- hex-char? [c]
  (boolean (and c (or (<= (int \0) (int c) (int \9))
                      (<= (int \a) (int c) (int \f))
                      (<= (int \A) (int c) (int \F))))))

(defn- escape-component
  "`s` with each character of `chars`, and each `%` that does not start a
   valid `%XX`, percent-encoded (uppercase hex, the serializer's form).
   A valid `%XX` is left exactly as it is; nothing is decoded."
  [s chars]
  (when s
    (let [n (count s)
          sb (StringBuilder.)]
      (loop [i 0]
        (if (< i n)
          (let [c (.charAt ^String s i)]
            (cond
              (= c \%) (if (and (< (+ i 2) n)
                                (hex-char? (.charAt ^String s (inc i)))
                                (hex-char? (.charAt ^String s (+ i 2))))
                         (.append sb c)
                         (.append sb "%25"))
              (contains? chars c) (.append sb (format "%%%02X" (int c)))
              :else (.append sb c))
            (recur (inc i)))
          (str sb))))))

(def ^:private hierarchical-prefix-re
  "`scheme://authority` — the same prefix sl-1f1f's address split reads."
  #"^[A-Za-z][A-Za-z0-9+.-]*://[^/?#]*")

(def ^:private opaque-re
  "A scheme with no `//` after it: about:blank, data:, mailto: — an opaque
   address, passed to URI untouched."
  #"^[A-Za-z][A-Za-z0-9+.-]*:(?!//)")

(defn- split-as-reported
  "`s` split without a parser, as sl-1f1f's capture splits it: an optional
   `scheme://authority` prefix, then the first `#` starts the fragment and
   the first `?` before it the query. `{:prefix :path :query :fragment}`,
   every part exactly as in `s` (absent query/fragment nil); nil for an
   opaque address."
  [s]
  (let [s (str s)]
    (when-not (and (re-find opaque-re s) (not (re-find hierarchical-prefix-re s)))
      (let [prefix (or (re-find hierarchical-prefix-re s) "")
            after (subs s (count prefix))
            hash-at (str/index-of after "#")
            before-hash (if hash-at (subs after 0 hash-at) after)
            query-at (str/index-of before-hash "?")]
        {:prefix prefix
         :path (if query-at (subs before-hash 0 query-at) before-hash)
         :query (when query-at (subs before-hash (inc query-at)))
         :fragment (when hash-at (subs after (inc hash-at)))}))))

(defn authority
  "sl-bfmd (b): the scheme, host and port of `s`, read off
   `split-as-reported`'s `scheme://authority` prefix — the one address
   reader, so a host java.net.URI drops (an underscore, as in a
   docker-compose service name `app_web`) is read as WHATWG reads it.
   `{:scheme :host :port}` (`:port` nil when absent; `:host` bare, a v6
   literal without its brackets), or nil when `s` has no `scheme://`
   prefix (`localhost:4200` reads as the scheme `localhost`)."
  [s]
  (when-let [{:keys [prefix]} (split-as-reported s)]
    (when-let [[_ scheme auth] (re-matches #"^([A-Za-z][A-Za-z0-9+.-]*)://(.*)$" prefix)]
      (let [hostport (last (str/split auth #"@" -1))
            [_ v6 v6-port] (re-matches #"^\[([^\]]*)\](?::(\d*))?$" hostport)
            [_ h p] (when-not v6 (re-matches #"^([^:]*)(?::(\d*))?$" hostport))
            port (or v6-port p)]
        (when (or v6 h)
          {:scheme scheme
           :host (or v6 h)
           :port (when (seq port) (parse-long port))})))))

(defn escape-for-uri
  "sl-u4nl: `s` with only what WHATWG leaves raw and java.net.URI refuses
   percent-encoded, per component (`uri-rejected-raw`, plus a `%` that does
   not start a valid `%XX`), split as `split-as-reported` splits it; the
   prefix kept as is. An opaque address is returned unchanged. For PARSING
   AND COMPARING only — what a record or a mismatch shows is the address
   as the browser reported it, or as the author wrote it."
  [s]
  (if-let [{:keys [prefix path query fragment]} (split-as-reported s)]
    (str prefix
         (escape-component path (:path uri-rejected-raw))
         (when query (str "?" (escape-component query (:query uri-rejected-raw))))
         (when fragment (str "#" (escape-component fragment (:fragment uri-rejected-raw)))))
    (str s)))

(defn- as-given
  "The parts of `s` to SHOW (sl-u4nl, Tower's guard): `{:path :query
   :fragment}` exactly as in `s`, never the escaped form compared."
  [s]
  (select-keys (split-as-reported s) [:path :query :fragment]))

(defn parse-url
  "Parse a URL (absolute or relative) into raw, undecoded parts, after
   `escape-for-uri` (sl-u4nl) — so the parts carry those few characters
   percent-encoded, the same on both sides of every comparison.

   Returns {:ok {:scheme :authority :path :query :fragment}} — absent
   components are nil; an opaque address (about:blank) has a nil path — or
   {:error {:type :url/unparseable ...}} naming the address as given."
  [s]
  (try
    (let [uri (URI. (escape-for-uri s))]
      {:ok {:scheme (.getScheme uri)
            :authority (.getRawAuthority uri)
            :path (.getRawPath uri)
            :query (.getRawQuery uri)
            :fragment (.getRawFragment uri)}})
    (catch URISyntaxException e
      {:error {:type :url/unparseable
               :message (str "Unparseable URL: \"" s "\" (" (ex-message e) ")")
               :input s}})))

(defn normalize-path
  "Region-frame path normalization: nil/empty -> \"/\"; trailing slashes
   stripped except the root itself."
  [p]
  (let [p (or p "")]
    (if (str/blank? p)
      "/"
      (let [stripped (str/replace p #"/+$" "")]
        (if (str/blank? stripped) "/" stripped)))))

;; -----------------------------------------------------------------------------
;; Path patterns (sl-ltlf) — the ONE home of the :location :path grammar
;;
;; A declared :path may carry `:name` parameter segments (`/article/:slug`)
;; and a trailing `*` splat (`/docs/*`). Nothing else — no regex constraints,
;; no optional segments, no query routing (Chair 2026-10-23: no
;; "meta-language for every router"; exotic needs stay with the deferral
;; valve, a custom assertion). The loader's spec, the resolver and
;; `region-match` all read the grammar from here.
;; -----------------------------------------------------------------------------

(def ^:private param-segment-re #":[A-Za-z][A-Za-z0-9_-]*")

(defn- param-segment? [seg] (boolean (re-matches param-segment-re seg)))
(defn- splat-segment? [seg] (= "*" seg))

(def ^:private router-chars
  "Characters that spell someone else's router grammar inside a literal
   segment; refused so a `{slug}`, `(x)`, `:slug?` or `a*` is a load error,
   not a literal nobody will ever match."
  ;; sl-9y56 (d): `<slug>` (how our own changelog spelt the Conduit
  ;; route), `[id]` and `$id` are the same mistake, and a raw space never
  ;; reaches a browser's address. A `:` INSIDE a segment stays a literal:
  ;; real paths carry one (`/wiki/Help:Contents`), so `/user-:id` cannot
  ;; be told from them.
  #{\* \( \) \{ \} \? \< \> \[ \] \$})

(defn path-segments
  "The segments of a region-normalized path (`normalize-path`): root → [],
   `/a//b` keeps its empty middle segment."
  [p]
  (let [n (normalize-path p)]
    (if (= "/" n) [] (vec (rest (str/split n #"/" -1))))))

(defn valid-path-pattern?
  "Is `p` a well-formed :location :path (the loader's spec calls this)? A
   string starting with `/` whose every segment is a literal (no router
   characters — `<…>`, `[…]`, `{…}`, `$` — and no whitespace, sl-9y56;
   a `:` inside a segment is a literal), a `:name` parameter
   (`:` + `[A-Za-z][A-Za-z0-9_-]*`), or `*` as the LAST segment only."
  [p]
  (boolean
   (and (string? p)
        (str/starts-with? p "/")
        ;; sl-v3ef: a hash route ("/#/article/:slug") puts its "path" in the
        ;; URL fragment, which no region match reads — refused at load
        ;; until hash routing is designed (sl-tspr)
        (not (str/includes? p "#"))
        (let [segs (path-segments p)
              last-i (dec (count segs))]
          (every? (fn [[i seg]]
                    (cond
                      (splat-segment? seg)        (= i last-i)
                      (str/starts-with? seg ":")  (param-segment? seg)
                      :else                       (not-any? #(or (router-chars %)
                                                                     (Character/isWhitespace (char %)))
                                                                seg)))
                  (map-indexed vector segs))))))

(defn literal-segment-advice
  "How to write the first literal segment of `p` that the grammar refuses
   (sl-9y56 d), or nil: a parameter is a whole `:name` segment; a space is
   percent-encoded, as the browser's address carries it."
  [p]
  (when (string? p)
    (some (fn [seg]
            (cond
              (or (str/starts-with? seg ":") (splat-segment? seg)) nil
              (some #(Character/isWhitespace (char %)) seg)
              (str "segment " (pr-str seg) " has a space — a browser's address never"
                   " carries one raw; write it percent-encoded (" (pr-str (str/replace seg #"\s" "%20")) ")")
              (some #{\< \> \[ \] \$ \{ \}} seg)
              (str "segment " (pr-str seg) " spells a parameter in another router's grammar —"
                   " a parameter here is a whole segment, \":name\" (\"/article/:slug\")")
              :else nil))
          (path-segments p))))

(defn parametric-path?
  "Does `p` carry a `:name` parameter or a trailing `*`?"
  [p]
  (boolean (some #(or (splat-segment? %) (param-segment? %)) (path-segments p))))

(defn path-params
  "The `:name` parameters of a path pattern, in order, as keywords
   (`/a/:x/b/:y` → `[:x :y]`); [] for a literal path."
  [p]
  (into [] (comp (filter param-segment?) (map #(keyword (subs % 1)))) (path-segments p)))

(defn match-path
  "Segment-wise region match of the `actual` path against the `pattern`
   path. Both are region-normalized (trailing slashes, root). A literal
   segment must equal its actual segment byte-for-byte (raw, undecoded —
   the deferral valve); a `:name` segment matches exactly one NON-EMPTY
   actual segment and binds it; a trailing `*` matches every remaining
   actual segment, ZERO or more (`/docs/*` is on-region at `/docs`), bound
   under :*. Leftover segments on either side without a splat → no match.

   Returns nil on mismatch, else the bound params map — {} for a literal
   pattern. The params come free from the walk; nothing consumes them yet."
  [pattern actual]
  (loop [ps (seq (path-segments pattern))
         as (seq (path-segments actual))
         params {}]
    (let [p (first ps) a (first as)]
      (cond
        (and (nil? ps) (nil? as))              params
        (nil? ps)                               nil
        (and (splat-segment? p) (nil? (next ps))) (assoc params :* (str/join "/" as))
        (nil? as)                               nil
        (param-segment? p)                      (when-not (str/blank? a)
                                                  (recur (next ps) (next as)
                                                         (assoc params (keyword (subs p 1)) a)))
        (= p a)                                 (recur (next ps) (next as) params)
        :else                                   nil))))

(defn query-multimap
  "Parse a raw query string into an ordered multimap {key -> [values...]}.
   Raw strings only — no percent-decoding (ruled deferral). A key with no `=`
   maps to nil; `k=` maps to \"\". nil/empty query -> {}."
  [q]
  (if (str/blank? q)
    {}
    (reduce (fn [acc pair]
              (let [[k v] (str/split pair #"=" 2)]
                (update acc k (fnil conj []) v)))
            {}
            (remove str/blank? (str/split q #"&")))))

;; -----------------------------------------------------------------------------
;; Literal resolution (sl-34ec)
;; -----------------------------------------------------------------------------

(s/def ::ok string?)
(s/def ::literal? boolean?)
(s/def ::type #{:url/unparseable :intent/missing-base-url
                :intent/invalid-base-url})
(s/def ::error (s/keys :req-un [::type ::message]))
(s/def ::resolve-result (s/or :ok (s/keys :req-un [::ok])
                              :error (s/keys :req-un [::error])))

(defn resolve-literal
  "Resolve a location-slot LITERAL per RFC 3986 relative resolution against
   `base-url` (sl-34ec ruling): a scheme-ful literal passes through UNTOUCHED
   (byte-identical); a schemeless literal resolves via java.net.URI/.resolve —
   '/login' root-relative, 'Login' path-relative per the RFC merge (base
   'http://h' + 'Login' -> 'http://h/Login').

   Named refs never come here — their assembly stays in
   intent.resolve/resolve-location (the sl-4mv8 single assembly point for
   refs, string-concat with pinned join semantics). This fn is the assembly
   point for literals; region assertions use neither (host is discarded
   there by design).

   Returns {:ok url} or {:error {:type ... :message ...}}:
   - :url/unparseable — the literal itself doesn't parse
   - :intent/missing-base-url — schemeless literal, no usable base-url;
     message states both exits (configure :base-url / use an absolute URL)
   - :intent/invalid-base-url — base-url present but doesn't parse"
  [literal base-url]
  (let [parsed (parse-url literal)]
    (cond
      (:error parsed) parsed

      (some? (:scheme (:ok parsed)))
      {:ok literal}

      (str/blank? base-url)
      {:error {:type :intent/missing-base-url
               :message (str "Relative location literal '" literal "' has no "
                             "base URL to resolve against - add :base-url to "
                             "the :web interface config, or use an absolute "
                             "URL")
               :literal literal}}

      :else
      ;; sl-ryjr: the literal parsed only once escaped, so it is resolved
      ;; escaped — `.resolve` of a String runs URI.create on what it is
      ;; given, and the raw `|` threw IllegalArgumentException past this
      ;; catch. An absolute literal (above) is still passed untouched.
      (try
        {:ok (str (.resolve (URI. base-url) (URI. (escape-for-uri literal))))}
        (catch URISyntaxException e
          {:error {:type :intent/invalid-base-url
                   :message (str "Interface :base-url \"" base-url "\" is not "
                                 "a parseable URL (" (ex-message e) ")")
                   :base-url base-url}})))))

(s/fdef resolve-literal
  :args (s/cat :literal string? :base-url (s/nilable string?))
  :ret ::resolve-result)

;; -----------------------------------------------------------------------------
;; Match fns
;; -----------------------------------------------------------------------------

(defn- unparseable-mismatch
  [which err]
  {:reason :unparseable
   :message (str (if (= which :expected) "Expected" "Actual")
                 " URL is unparseable: " (:message err))
   which (:input err)})

(defn region-match
  "Region-frame comparison: nil when `actual-url` is on the same region as
   `expected-url` (normalized path + fragment equal; query stripped; scheme
   and host ignored), else a mismatch map.

   The expected path is read as a DECLARED pattern (`match-path`: `:name`
   and a trailing `*`), unless `opts` carries `:literal? true` (sl-ryjr):
   then it is an address, every segment compared as characters. A quoted
   or captured location is literal (quoted = literal, always, sl-iseq); a
   pattern's one home is an intent's :location :path."
  ([expected-url actual-url] (region-match expected-url actual-url nil))
  ([expected-url actual-url {:keys [literal?]}]
    (let [e (parse-url expected-url)
          a (parse-url actual-url)]
      (cond
        (:error e) (unparseable-mismatch :expected (:error e))
        (:error a) (unparseable-mismatch :actual (:error a))

        ;; sl-u4nl (Chair 11-22): an opaque address (about:blank, data:) has
        ;; no path, which normalized to "/" and so sat on every root door
        (or (nil? (:path (:ok e))) (nil? (:path (:ok a))))
        {:reason :opaque
         :message (str "Expected region '" expected-url "' but browser is on '" actual-url
                       "', an address with no path, which is on no region")
         :expected expected-url :actual actual-url}

        :else
        (let [ep (normalize-path (:path (:ok e)))
              ap (normalize-path (:path (:ok a)))
              ef (or (:fragment (:ok e)) "")
              af (or (:fragment (:ok a)) "")
              ;; sl-u4nl: compared escaped, SHOWN as given
              se (as-given expected-url)
              sa (as-given actual-url)
              sep (normalize-path (:path se))
              sap (normalize-path (:path sa))
              sef (or (:fragment se) "")
              saf (or (:fragment sa) "")]
          (cond
            ;; sl-ltlf: segment-wise — a declared `:name` or trailing `*` in
            ;; the expected path matches here; a literal path compares as it
            ;; always did. sl-ryjr: a literal location never reads as one.
            (if literal? (not= ep ap) (nil? (match-path ep ap)))
            {:reason :path
             :message (str "Expected region '" sep "' but browser is on '" sap
                           "' (actual URL: '" actual-url "'; query ignored)")
             :expected sep :actual sap}

            (not= ef af)
            {:reason :fragment
             :message (str "Expected fragment '" sef "' but browser has '" saf
                           "' (region '" sep "'; actual URL: '" actual-url "')")
             :expected sef :actual saf}

            :else nil))))))

(defn exact-match
  "Exactly-frame comparison: nil when `actual-url` is structurally equal to
   `expected-url` (scheme+authority, exact path, exact fragment, query as an
   ordered multimap), else a mismatch map. The expectation must be a full URL —
   'exactly' names an exact resource, which includes its host."
  [expected-url actual-url]
  (let [e (parse-url expected-url)
        a (parse-url actual-url)]
    (cond
      (:error e) (unparseable-mismatch :expected (:error e))
      (:error a) (unparseable-mismatch :actual (:error a))
      :else
      (let [{es :scheme ea :authority ep :path eq :query ef :fragment} (:ok e)
            {as :scheme aa :authority ap :path aq :query af :fragment} (:ok a)
            ;; sl-u4nl: compared escaped, SHOWN as given
            {sep :path seq' :query sef :fragment} (as-given expected-url)
            {sap :path saq :query saf :fragment} (as-given actual-url)]
        (cond
          (or (nil? es) (nil? ea))
          {:reason :not-a-full-url
           :message (str "'should be on exactly' requires a full URL (scheme + "
                         "host), got '" expected-url "' — add :base-url to the "
                         ":web interface config, or use an absolute URL; for a "
                         "region-level assertion use 'should be on'")
           :expected expected-url}

          (or (not= es as) (not= ea aa))
          {:reason :scheme-authority
           :message (str "Expected exactly '" es "://" ea "...' but browser is "
                         "on '" (or as "") "://" (or aa "") "...' (actual URL: '"
                         actual-url "')")
           :expected (str es "://" ea) :actual (str as "://" aa)}

          (not= (or ep "") (or ap ""))
          {:reason :path
           :message (str "Expected exactly path '" (or sep "") "' but browser is "
                         "on '" (or sap "") "' (actual URL: '" actual-url "')")
           :expected (or sep "") :actual (or sap "")}

          (not= (or ef "") (or af ""))
          {:reason :fragment
           :message (str "Expected exactly fragment '" (or sef "") "' but browser "
                         "has '" (or saf "") "' (actual URL: '" actual-url "')")
           :expected (or sef "") :actual (or saf "")}

          (not= (query-multimap eq) (query-multimap aq))
          {:reason :query
           :message (str "Expected exactly query '" (or seq' "") "' but browser "
                         "has '" (or saq "") "' (structural comparison: cross-key "
                         "order ignored, duplicate-key value order significant)")
           :expected (query-multimap seq') :actual (query-multimap saq)}

          :else nil)))))

(s/fdef region-match
  :args (s/cat :expected-url string? :actual-url string?
               :opts (s/? (s/nilable (s/keys :opt-un [::literal?]))))
  :ret (s/nilable ::mismatch))

(s/fdef exact-match
  :args (s/cat :expected-url string? :actual-url string?)
  :ret (s/nilable ::mismatch))
