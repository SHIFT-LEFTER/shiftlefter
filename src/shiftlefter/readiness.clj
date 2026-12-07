(ns shiftlefter.readiness
  "Readiness probes for `setup.clj` that dial EVERY address of a hostname
   (sl-xiur; Conduit friction F8).

   The problem: the JVM resolves a hostname to a LIST of addresses — on a
   typical machine `localhost` is `127.0.0.1` then `::1` — and every JDK
   client (HttpURLConnection, java.net.http.HttpClient, a bare Socket)
   connects to the FIRST one only; there is no Happy Eyeballs in the JDK.
   Dev servers commonly bind one family alone (`ng serve` and `nitro dev`
   bind `[::1]`, many others bind `127.0.0.1`), so a readiness probe written
   the natural way reports a server down that curl and Chrome, which try
   both, reach fine. Flipping `java.net.preferIPv6Addresses` only reorders
   the list and moves the failure to the other camp, so it is not the fix.

   What this namespace does instead: resolve the host, try each address in
   turn until one answers (a TCP connect — the cheapest truthful signal that
   SOMETHING listens), repeat until a deadline, and either return the address
   that answered or throw a setup error that names every address tried and
   the refusal each gave. Nothing in the framework calls it for you; it is
   an optional helper for `:start` functions, never a default. `sl doctor`
   uses the same resolution to report which family a configured `:base-url`
   answers on.

   ```clojure
   (ns setup (:require [shiftlefter.readiness :as ready]))

   (defn start [_config]
     (let [{:keys [url address]} (ready/wait-for \"http://localhost:4200/\"
                                                 {:deadline-ms 60000})]
       (println \"frontend answers at\" url \"(\" address \")\")
       {}))
   ```

   `wait-for` accepts a URL string, a `{:host :port}` map, or `[host port]`.
   When given a URL it also returns `:url`, the caller's URL unchanged
   (sl-bfmd), beside `:address`, the literal that answered."
  (:require [clojure.string :as str]
            [shiftlefter.browser.url-match :as url-match])
  (:import (java.net ConnectException Inet6Address InetAddress InetSocketAddress
                     Socket SocketTimeoutException UnknownHostException)))

(set! *warn-on-reflection* true)

;; -----------------------------------------------------------------------------
;; Targets and addresses
;; -----------------------------------------------------------------------------

(defn- strip-brackets
  "`[::1]` -> `::1` (URI authority syntax for a v6 literal)."
  [^String host]
  (if (and (str/starts-with? host "[") (str/ends-with? host "]"))
    (subs host 1 (dec (count host)))
    host))

(defn- default-port [^String scheme]
  (case (some-> scheme str/lower-case)
    "https" 443
    "wss"   443
    "http"  80
    "ws"    80
    nil))

(defn parse-target
  "Normalize a readiness target to `{:host :port :url?}`.
   A URL string (`http://localhost:4200/path`), a map `{:host h :port p}`,
   or a vector `[host port]`. A URL without a port takes the scheme default.
   Throws ex-info `:readiness/bad-target` when nothing usable is in it."
  [target]
  (let [bad (fn [why] (throw (ex-info (str "readiness: bad target " (pr-str target) " — " why)
                                      {:type :readiness/bad-target :target target})))]
    (cond
      (string? target)
      ;; sl-bfmd (b): read by url-match's one address reader, not
      ;; java.net.URI — which drops a host with an underscore
      ;; (`http://app_web:4200`) and reads `localhost:4200` as a scheme
      (let [{:keys [scheme host port] :as parts} (url-match/authority target)]
        (when-not parts
          (bad (if (re-matches #"^[^/:\s]+:\d+(/.*)?$" target)
                 (str "no scheme — add http:// (" (pr-str (str "http://" target)) ")")
                 "not a URL with scheme://host")))
        (when (str/blank? host) (bad "no host in URL"))
        (let [port (or port (default-port scheme))]
          (when-not port (bad "no port and no known scheme default"))
          {:host (strip-brackets host) :port port :url target}))

      (map? target)
      (let [{:keys [host port]} target]
        (when-not (and (string? host) (not (str/blank? host))) (bad ":host must be a non-blank string"))
        (when-not (pos-int? port) (bad ":port must be a positive integer"))
        {:host (strip-brackets host) :port port})

      (and (sequential? target) (= 2 (count target)))
      (parse-target {:host (first target) :port (second target)})

      :else (bad "expected a URL string, {:host :port}, or [host port]"))))

(defn- compress-v6
  "RFC 5952 text form of a full eight-group IPv6 address: leading zeros
   dropped, the longest run of two or more zero groups (leftmost on a tie)
   collapsed to `::`. `0:0:0:0:0:0:0:1` -> `::1`. The JVM's getHostAddress
   gives the long form, which no one types into a URL."
  [^String full]
  (let [groups (mapv #(Integer/toHexString (Integer/parseInt % 16)) (str/split full #":"))
        n      (count groups)
        best   (loop [i 0 best nil]                ; longest zero run; leftmost on a tie
                 (cond
                   (>= i n) best
                   (= "0" (groups i))
                   (let [len (count (take-while #(= "0" %) (subvec groups i)))]
                     (recur (+ i len) (if (> len (:len best 0)) {:start i :len len} best)))
                   :else (recur (inc i) best)))]
    (if (< (:len best 0) 2)
      (str/join ":" groups)
      (let [{:keys [start len]} best]
        (str (str/join ":" (subvec groups 0 start))
             "::"
             (str/join ":" (subvec groups (+ start len))))))))

(defn literal
  "The URL-ready literal of an address: `127.0.0.1`, or `[::1]` for IPv6
   (RFC 5952 compressed, bracketed, scope id dropped)."
  [^InetAddress addr]
  (let [s (.getHostAddress addr)]
    (if (instance? Inet6Address addr)
      (str "[" (compress-v6 (first (str/split s #"%"))) "]")
      s)))

(defn addresses
  "Every address the JVM resolves `host` to, in the JVM's own order (the
   first is the one a plain client would dial). A literal address resolves
   to itself. Empty vector when the host does not resolve."
  [^String host]
  (try
    (vec (InetAddress/getAllByName (strip-brackets host)))
    (catch UnknownHostException _ [])))

;; -----------------------------------------------------------------------------
;; Dialing
;; -----------------------------------------------------------------------------

(defn- dial
  "TCP-connect to `addr`:`port` with `timeout-ms`. Returns nil when the
   connect succeeds, else a short reason string."
  [^InetAddress addr port timeout-ms]
  (try
    (with-open [s (Socket.)]
      (.connect s (InetSocketAddress. addr (int port)) (int timeout-ms)))
    nil
    (catch ConnectException e (or (ex-message e) "connection refused"))
    (catch SocketTimeoutException _ (str "no answer within " timeout-ms " ms"))
    (catch Exception e (str (.getSimpleName (class e)) ": " (ex-message e)))))

(defn loopback-host?
  "Is `host` this machine by NAME or literal — `localhost` (and RFC 6761's
   `*.localhost`), `127.0.0.0/8`, `::1` — decided without a DNS lookup
   (sl-bfmd c: `sl doctor` dials only these, so it never makes an outbound
   connection to a remote :base-url)."
  [host]
  (let [h (str/lower-case (strip-brackets (str host)))]
    (boolean
     (or (= "localhost" h)
         (str/ends-with? h ".localhost")
         (re-matches #"127(\.\d{1,3}){3}" h)
         (= "::1" h)
         (re-matches #"(0{1,4}:){7}0{0,3}1" h)))))

(defn probe
  "One pass over every address of the target: dial each once. Returns
   `{:host :port :addresses [{:address InetAddress :literal \"…\" :answers? bool :refusal \"…\"?} …]}`
   in resolution order. Never throws for a refusal; an unresolvable host
   yields an empty `:addresses`. `sl doctor`'s one-line report reads this."
  ([target] (probe target {}))
  ([target {:keys [connect-timeout-ms] :or {connect-timeout-ms 1000}}]
   (let [{:keys [host port]} (parse-target target)]
     {:host host
      :port port
      :addresses (mapv (fn [^InetAddress a]
                         (let [refusal (dial a port connect-timeout-ms)]
                           (cond-> {:address a :literal (literal a) :answers? (nil? refusal)}
                             refusal (assoc :refusal refusal))))
                       (addresses host))})))

(defn- describe-refusals [{:keys [port addresses]}]
  (if (empty? addresses)
    "the host does not resolve"
    (str/join ", " (map (fn [{:keys [literal refusal]}]
                          (str literal ":" port " (" (or refusal "answered") ")"))
                        addresses))))

(defn- now-ms
  "The clock wait-for reads (a seam: tests drive a fake one)."
  []
  (System/currentTimeMillis))

(defn- sleep!
  "The pause between passes (a seam, as now-ms)."
  [ms]
  (Thread/sleep (long ms)))

(defn- timed-pass
  "One pass over `addrs` for wait-for (sl-p6bd): every address of the FIRST
   pass is dialed, each with the connect timeout capped at the time left
   (floored at 1 ms, so even a 0 ms deadline dials once); a later pass dials
   only while time is left, each dial capped the same way. Stops at the
   first address that answers. Returns the probe-shaped address maps."
  [addrs port connect-timeout-ms deadline first?]
  (loop [[a & more] addrs acc []]
    (if (nil? a)
      acc
      (let [left (- deadline (now-ms))]
        (if (and (not first?) (<= left 0))
          acc
          (let [t (max 1 (min connect-timeout-ms left))
                refusal (dial a port t)
                r (cond-> {:address a :literal (literal a) :answers? (nil? refusal)}
                    refusal (assoc :refusal refusal))]
            (if (nil? refusal) (conj acc r) (recur more (conj acc r)))))))))

(defn- not-ready [host port deadline-ms {:keys [addresses] :as pass}]
  (ex-info (str "nothing listening at " host ":" port " after " deadline-ms
                " ms — tried " (describe-refusals pass))
           {:type        :setup/not-ready
            :host        host
            :port        port
            :deadline-ms deadline-ms
            :addresses   (mapv :literal addresses)
            :refusals    (into {} (map (juxt :literal :refusal)) addresses)}))

(defn wait-for
  "Block until something listens at `target` on ANY of its addresses, or the
   deadline passes.

   `target` — a URL string, `{:host :port}`, or `[host port]` (see parse-target).
   opts: `:deadline-ms` (default 30000) total wait; `:interval-ms` (default
   250) pause between passes; `:connect-timeout-ms` (default 1000) per dial.

   Returns `{:host :port :address \"…\" :elapsed-ms n}` — `:address` is the
   bare literal that answered (`::1`, `127.0.0.1`) — plus `:url` when the
   target was a URL: the caller's URL, unchanged (sl-bfmd). The literal is
   only for the dial: a host swapped into the URL would change the TLS
   certificate name, the Host header and the browser origin. A client that
   dials the first address only can be pointed at `:address` explicitly.

   Throws ex-info `{:type :setup/not-ready :host :port :deadline-ms
   :addresses [literals] :refusals {literal reason}}` whose message names
   every address tried and the refusal each gave, so the author sees the
   family mismatch instead of a bare timeout."
  ([target] (wait-for target {}))
  ([target {:keys [deadline-ms interval-ms connect-timeout-ms]
            :or {deadline-ms 30000 interval-ms 250 connect-timeout-ms 1000}}]
   (let [{:keys [host port url]} (parse-target target)
         started  (now-ms)
         deadline (+ started deadline-ms)]
     ;; sl-p6bd (Warden 0.5.8): the deadline is the author's total wait.
     ;; The first pass always runs (a 0 ms deadline still dials once, and a
     ;; success there counts); after it, no dial and no sleep outlasts the
     ;; time left, and no pass starts after the deadline — so a success is
     ;; never taken late. Before, each pass dialed with the full connect
     ;; timeout and slept the whole interval past the deadline.
     (loop [first? true last-pass []]
       (let [addresses (timed-pass (addresses host) port connect-timeout-ms deadline first?)
             addresses (if (seq addresses) addresses last-pass)
             pass {:host host :port port :addresses addresses}
             hit (first (filter :answers? addresses))]
         (cond
           hit
           (let [lit ^String (:literal hit)]
             (cond-> {:host host
                      :port port
                      :address (strip-brackets lit)
                      :elapsed-ms (- (now-ms) started)}
               ;; sl-bfmd (a): the caller's URL, unchanged — the literal
               ;; is for the dial; rewriting the host changed the TLS
               ;; certificate name, the Host header and the browser origin
               url (assoc :url url)))

           (< (now-ms) deadline)
           (do (sleep! (min interval-ms (- deadline (now-ms))))
               (if (< (now-ms) deadline)
                 (recur false addresses)
                 (throw (not-ready host port deadline-ms pass))))

           :else
           (throw (not-ready host port deadline-ms pass))))))))
