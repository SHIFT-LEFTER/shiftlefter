(ns shiftlefter.browser.chrome
  "Chrome binary discovery and lifecycle helpers.

   This namespace provides Chrome-specific operations for the persistent
   browser mode introduced in STARLINKHORSE (0.2.6).

   ## Chrome Binary Discovery

   `find-binary` locates the Chrome executable with the following precedence:
   1. Config override: `{:chrome-path \"/custom/path\"}`
   2. OS-specific defaults:
      - macOS: `/Applications/Google Chrome.app/Contents/MacOS/Google Chrome`
      - Linux: search PATH for `google-chrome`, `google-chrome-stable`, `chromium`

   ## CDP Endpoint Probe

   `probe-cdp` checks if Chrome is alive by hitting its CDP endpoint:
   `http://127.0.0.1:<port>/json/version`

   ## Chrome Launcher

   `launch!` spawns Chrome with debug port and user-data-dir, waits for CDP ready.

   ## Process Management

   `kill-by-pid!` terminates a Chrome process by PID.

   ## Error Types

   - `:persistent/chrome-not-found` — Chrome binary not found at expected path
   - `:persistent/os-not-supported` — OS not yet supported (Windows)
   - `:persistent/chrome-launch-failed` — Chrome process failed to start
   - `:persistent/cdp-not-ready` — CDP endpoint didn't come up in time
   - `:persistent/no-port-available` — No available port found in search range"
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.java.shell :as shell]
            [clojure.string :as str])
  (:import [java.net HttpURLConnection URL]
           [java.io IOException]))

;; -----------------------------------------------------------------------------
;; OS Detection
;; -----------------------------------------------------------------------------

(defn- get-os
  "Detect the current operating system.
   Returns :macos, :linux, :windows, or :unknown."
  []
  (let [os-name (System/getProperty "os.name")
        os-lower (some-> os-name .toLowerCase)]
    (cond
      (nil? os-lower)                       :unknown
      (.contains os-lower "mac")            :macos
      (.contains os-lower "linux")          :linux
      (.contains os-lower "windows")        :windows
      :else                                 :unknown)))

;; -----------------------------------------------------------------------------
;; OS-Specific Paths
;; -----------------------------------------------------------------------------

(def ^:private macos-chrome-path
  "Default Chrome path on macOS."
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")

(def ^:private linux-chrome-candidates
  "Chrome executable names to search for on Linux, in preference order."
  ["google-chrome" "google-chrome-stable" "chromium-browser" "chromium"])

(defn- find-on-path
  "Search PATH for an executable by name.
   Returns the full path if found, nil otherwise."
  [executable-name]
  (when-let [result (fs/which executable-name)]
    (str result)))

(defn- find-linux-chrome
  "Find Chrome on Linux by searching PATH for known executable names.
   Returns path string or nil."
  []
  (some find-on-path linux-chrome-candidates))

;; -----------------------------------------------------------------------------
;; Errors
;; -----------------------------------------------------------------------------

(defn- chrome-not-found-error
  "Build a :persistent/chrome-not-found error."
  [searched-paths]
  {:errors [{:type :persistent/chrome-not-found
             :message "Chrome binary not found"
             :data {:searched-paths searched-paths}}]})

(defn- os-not-supported-error
  "Build a :persistent/os-not-supported error."
  [os-name]
  {:errors [{:type :persistent/os-not-supported
             :message (str "Operating system not yet supported: " os-name)
             :data {:os os-name
                    :supported-os [:macos :linux]}}]})

;; -----------------------------------------------------------------------------
;; Public API
;; -----------------------------------------------------------------------------

(defn find-binary
  "Find the Chrome executable path.

   Checks for Chrome in the following order:
   1. Config override (if `:chrome-path` provided in opts)
   2. OS-specific default locations

   Options:
   - `:chrome-path` — explicit path to Chrome binary (skips OS detection)

   Returns:
   - Success: path string (e.g., \"/Applications/Google Chrome.app/.../Google Chrome\")
   - Error: `{:errors [{:type :persistent/chrome-not-found ...}]}`
           or `{:errors [{:type :persistent/os-not-supported ...}]}`

   Examples:
   ```clojure
   ;; Use OS defaults
   (find-binary)
   ;; => \"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome\"

   ;; With config override
   (find-binary {:chrome-path \"/custom/path/chrome\"})
   ;; => \"/custom/path/chrome\"

   ;; When not found
   (find-binary {:chrome-path \"/nonexistent\"})
   ;; => {:errors [{:type :persistent/chrome-not-found ...}]}
   ```"
  ([]
   (find-binary {}))
  ([opts]
   (if-let [override-path (:chrome-path opts)]
     ;; Config override — verify it exists
     (if (fs/exists? override-path)
       override-path
       (chrome-not-found-error [override-path]))
     ;; OS-specific detection
     (let [os (get-os)]
       (case os
         :macos
         (if (fs/exists? macos-chrome-path)
           macos-chrome-path
           (chrome-not-found-error [macos-chrome-path]))

         :linux
         (if-let [path (find-linux-chrome)]
           path
           (chrome-not-found-error linux-chrome-candidates))

         :windows
         (os-not-supported-error "Windows")

         ;; :unknown or other
         (os-not-supported-error (System/getProperty "os.name")))))))

(defn binary-exists?
  "Check if a Chrome binary path exists and is executable.
   Returns true/false."
  [path]
  (and (some? path)
       (fs/exists? path)
       (fs/executable? path)))

;; -----------------------------------------------------------------------------
;; CDP Endpoint Probe
;; -----------------------------------------------------------------------------

(def ^:private default-probe-timeout-ms
  "Default timeout for CDP probe requests."
  1000)

(defn- cdp-version-url
  "Build the CDP version endpoint URL for a given port."
  [port]
  (str "http://127.0.0.1:" port "/json/version"))

(defn probe-cdp
  "Check if Chrome is alive by probing its CDP endpoint.

   Makes an HTTP GET request to `http://127.0.0.1:<port>/json/version`.

   Options:
   - `:timeout-ms` — connection/read timeout in milliseconds (default: 1000)

   Returns:
   - Chrome alive: `{:status :alive :version {...}}`
     where version contains Chrome's CDP response (Browser, Protocol-Version, etc.)
   - Chrome dead/not responding: `{:status :dead}`

   Examples:
   ```clojure
   ;; Chrome running with debug port 51234
   (probe-cdp 51234)
   ;; => {:status :alive
   ;;     :version {:Browser \"Chrome/120.0.6099.129\"
   ;;               :Protocol-Version \"1.3\"
   ;;               :User-Agent \"...\"
   ;;               :V8-Version \"...\"
   ;;               :WebKit-Version \"...\"
   ;;               :webSocketDebuggerUrl \"ws://...\"}}

   ;; Nothing on port 51234
   (probe-cdp 51234)
   ;; => {:status :dead}

   ;; With custom timeout
   (probe-cdp 51234 {:timeout-ms 500})
   ```"
  ([port]
   (probe-cdp port {}))
  ([port opts]
   (let [timeout-ms (get opts :timeout-ms default-probe-timeout-ms)
         url-str (cdp-version-url port)]
     (try
       (let [url (URL. url-str)
             conn ^HttpURLConnection (.openConnection url)]
         (try
           (.setRequestMethod conn "GET")
           (.setConnectTimeout conn timeout-ms)
           (.setReadTimeout conn timeout-ms)
           (.setInstanceFollowRedirects conn false)

           (let [response-code (.getResponseCode conn)]
             (if (= 200 response-code)
               (let [body (slurp (.getInputStream conn))
                     version (json/parse-string body true)]
                 {:status :alive
                  :version version})
               {:status :dead}))
           (finally
             (.disconnect conn))))
       (catch IOException _e
         ;; Connection refused, timeout, etc. — Chrome not responding
         {:status :dead})
       (catch Exception _e
         ;; Any other error — treat as dead
         {:status :dead})))))

;; -----------------------------------------------------------------------------
;; Window/Target Management
;; -----------------------------------------------------------------------------

(defn- cdp-list-url
  "Build the CDP list targets endpoint URL for a given port."
  [port]
  (str "http://127.0.0.1:" port "/json/list"))

(defn- cdp-new-url
  "Build the CDP new target endpoint URL for a given port."
  [port]
  (str "http://127.0.0.1:" port "/json/new?about:blank"))

(defn list-targets
  "List all targets (windows/tabs) in Chrome.

   Returns:
   - Success: `{:targets [...]}` where targets is a vector of target maps
   - Error: `{:error ...}`"
  [port]
  (try
    (let [url (URL. (cdp-list-url port))
          conn ^HttpURLConnection (.openConnection url)]
      (try
        (.setRequestMethod conn "GET")
        (.setConnectTimeout conn default-probe-timeout-ms)
        (.setReadTimeout conn default-probe-timeout-ms)
        (let [response-code (.getResponseCode conn)]
          (if (= 200 response-code)
            (let [body (slurp (.getInputStream conn))
                  targets (json/parse-string body true)]
              {:targets targets})
            {:error {:message (str "Unexpected response: " response-code)}}))
        (finally
          (.disconnect conn))))
    (catch Exception e
      {:error {:message (ex-message e)}})))

(defn create-window!
  "Create a new window/tab in Chrome via CDP.

   Opens about:blank in a new target.

   Returns:
   - Success: `{:target {...}}` with the new target info
   - Error: `{:error ...}`"
  [port]
  (try
    (let [url (URL. (cdp-new-url port))
          conn ^HttpURLConnection (.openConnection url)]
      (try
        (.setRequestMethod conn "PUT")
        (.setConnectTimeout conn default-probe-timeout-ms)
        (.setReadTimeout conn 5000) ; Give it more time to create window
        (let [response-code (.getResponseCode conn)]
          (if (= 200 response-code)
            (let [body (slurp (.getInputStream conn))
                  target (json/parse-string body true)]
              {:target target})
            {:error {:message (str "Unexpected response: " response-code)}}))
        (finally
          (.disconnect conn))))
    (catch Exception e
      {:error {:message (ex-message e)}})))

(defn ensure-window!
  "Ensure Chrome has at least one window/tab.

   Checks /json/list, and if empty, creates a new window via /json/new.

   Returns:
   - Success: `{:status :ok}` or `{:status :created}`
   - Error: `{:error ...}`"
  [port]
  (let [list-result (list-targets port)]
    (if (:error list-result)
      list-result
      (if (seq (:targets list-result))
        {:status :ok}
        ;; No targets — create a window
        (let [create-result (create-window! port)]
          (if (:error create-result)
            create-result
            {:status :created :target (:target create-result)}))))))

;; -----------------------------------------------------------------------------
;; Chrome Launcher
;; -----------------------------------------------------------------------------

(def ^:private default-cdp-ready-timeout-ms
  "Default timeout waiting for CDP endpoint to be ready after launch."
  10000)

(def ^:private cdp-poll-interval-ms
  "Interval between CDP probe attempts during startup."
  100)

(defn- chrome-launch-failed-error
  "Build a :persistent/chrome-launch-failed error."
  [message data]
  {:errors [{:type :persistent/chrome-launch-failed
             :message message
             :data data}]})

(defn- cdp-not-ready-error
  "Build a :persistent/cdp-not-ready error."
  [port timeout-ms]
  {:errors [{:type :persistent/cdp-not-ready
             :message (str "CDP endpoint not ready after " timeout-ms "ms")
             :data {:port port :timeout-ms timeout-ms}}]})

(defn build-chrome-args
  "Build Chrome command line arguments.

   Required:
   - :port — debug port
   - :user-data-dir — profile directory path

   Returns a vector of argument strings."
  [{:keys [port user-data-dir]}]
  [(str "--remote-debugging-port=" port)
   (str "--user-data-dir=" user-data-dir)
   "--no-first-run"
   "--no-default-browser-check"])

(defn- get-pid
  "Get the PID of a Process. Works on Java 9+."
  [^Process process]
  (.pid process))

(defn- wait-for-cdp-ready
  "Poll CDP endpoint until it responds or timeout.

   Returns {:status :ready} or {:status :timeout}."
  [port timeout-ms]
  (let [start-time (System/currentTimeMillis)
        deadline (+ start-time timeout-ms)]
    (loop []
      (let [result (probe-cdp port {:timeout-ms 200})]
        (cond
          (= :alive (:status result))
          {:status :ready :version (:version result)}

          (> (System/currentTimeMillis) deadline)
          {:status :timeout}

          :else
          (do
            (Thread/sleep cdp-poll-interval-ms)
            (recur)))))))

(defn launch!
  "Launch Chrome with debug port and user-data-dir.

   Spawns a Chrome process with the specified configuration and waits for
   the CDP endpoint to become ready.

   Required options:
   - `:port` — debug port (e.g., 51234)
   - `:user-data-dir` — path to Chrome profile directory

   Optional:
   - `:chrome-path` — explicit path to Chrome binary (default: auto-detect)
   - `:cdp-timeout-ms` — timeout waiting for CDP ready (default: 10000)
   - `:extra-args` — INTERNAL (sl-3j7c): arguments appended after the
     wardrobe's own four, e.g. `[\"--headless=new\"]` for the live tests'
     headless costumes. Not reachable from config or the CLI; the user-facing
     flag sets are sl-n4wb, which replaces this.

   Returns:
   - Success: `{:pid <long> :port <int> :process <Process>}`
   - Error: `{:errors [{:type :persistent/... ...}]}`

   Examples:
   ```clojure
   (launch! {:port 51234
             :user-data-dir \"/tmp/test-profile\"})
   ;; => {:pid 12345 :port 51234 :process #object[Process ...]}

   ;; CDP endpoint is now reachable
   (probe-cdp 51234)
   ;; => {:status :alive ...}
   ```"
  [{:keys [port user-data-dir chrome-path cdp-timeout-ms extra-args]
    :or {cdp-timeout-ms default-cdp-ready-timeout-ms}}]
  (let [;; Find Chrome binary
        binary (if chrome-path
                 (if (fs/exists? chrome-path)
                   chrome-path
                   (chrome-not-found-error [chrome-path]))
                 (find-binary))]
    (if (:errors binary)
      ;; Binary not found
      binary
      ;; Build args and launch
      (let [args (build-chrome-args {:port port
                                     :user-data-dir user-data-dir})
            cmd (into (into [binary] args) extra-args)]
        (try
          (let [builder (ProcessBuilder. ^java.util.List cmd)
                _ (.redirectErrorStream builder true)
                ;; sl-3j7c: Chrome's output goes nowhere rather than into a
                ;; pipe nothing reads. A costume's Chrome outlives the
                ;; command that launched it (init, launch); a pipe would
                ;; tie it to that JVM (writes after the JVM exits) and, read
                ;; by nobody, could fill and block Chrome.
                _ (.redirectOutput builder java.lang.ProcessBuilder$Redirect/DISCARD)
                process (.start builder)
                pid (get-pid process)
                ready-result (wait-for-cdp-ready port cdp-timeout-ms)]
            (if (= :ready (:status ready-result))
              {:pid pid
               :port port
               :process process}
              ;; CDP didn't come up — kill the process and return error
              (do
                (.destroyForcibly process)
                (cdp-not-ready-error port cdp-timeout-ms))))
          (catch Exception e
            (chrome-launch-failed-error
             (str "Failed to start Chrome: " (ex-message e))
             {:cmd cmd})))))))

;; -----------------------------------------------------------------------------
;; Clean shutdown over CDP (sl-3j7c)
;; -----------------------------------------------------------------------------

(defn send-browser-close!
  "Ask the Chrome serving `port` to shut itself down, through its own
   DevTools websocket (CDP `Browser.close`) — the clean path, which lets
   Chrome flush its cookies to disk. A kill does not: measured in the
   sl-3j7c spike, a SIGTERM one second after a write lost the cookie.

   Returns {:ok :sent} or {:error {:message ...}}. Does not wait for the
   process to exit; the caller does, by pid."
  [port]
  (let [{:keys [status version]} (probe-cdp port)
        ws-url (:webSocketDebuggerUrl version)]
    (if-not (and (= :alive status) ws-url)
      {:error {:message (str "no DevTools endpoint on port " port)}}
      (try
        (let [client (java.net.http.HttpClient/newHttpClient)
              done (promise)
              listener (reify java.net.http.WebSocket$Listener
                         (onText [_ ws _data _last]
                           (deliver done :answered)
                           (.request ^java.net.http.WebSocket ws 1)
                           nil)
                         (onClose [_ _ws _code _reason]
                           (deliver done :closed)
                           nil)
                         (onError [_ _ws _err]
                           (deliver done :error)))
              ws (.join (.buildAsync (.newWebSocketBuilder client)
                                     (java.net.URI/create ws-url) listener))]
          (.join (.sendText ^java.net.http.WebSocket ws "{\"id\":1,\"method\":\"Browser.close\"}" true))
          ;; Chrome answers, or drops the socket as it exits; either is fine.
          (deref done 2000 :no-answer)
          (try (.abort ^java.net.http.WebSocket ws) (catch Exception _ nil))
          {:ok :sent})
        (catch Exception e
          {:error {:message (str "Browser.close on port " port " failed: " (ex-message e))}})))))

;; -----------------------------------------------------------------------------
;; Process Management
;; -----------------------------------------------------------------------------

(def ^:private default-kill-wait-ms
  "Default timeout waiting for process to exit after kill signal."
  2000)

(def ^:private kill-poll-interval-ms
  "Interval between alive checks when waiting for process exit."
  50)

(defn- wait-for-exit
  "Wait for a ProcessHandle to exit, with timeout.
   Returns true if process exited, false if timeout."
  [^java.lang.ProcessHandle handle timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (cond
        (not (.isAlive handle)) true
        (> (System/currentTimeMillis) deadline) false
        :else (do (Thread/sleep kill-poll-interval-ms) (recur))))))

(defn kill-by-pid!
  "Kill a Chrome process by PID and wait for it to exit.

   Uses `kill -TERM` for graceful shutdown, falls back to `kill -KILL` if needed.
   Waits up to 2 seconds for the process to actually terminate.

   Returns:
   - Success: `{:killed true :pid <pid>}`
   - Not running: `{:killed false :pid <pid> :reason :not-running}`
   - Error: `{:killed false :pid <pid> :reason :error :message \"...\"}`

   Examples:
   ```clojure
   (kill-by-pid! 12345)
   ;; => {:killed true :pid 12345}
   ```"
  [pid]
  (try
    (let [process-handle (java.lang.ProcessHandle/of pid)]
      (if (.isPresent process-handle)
        (let [handle (.get process-handle)
              destroyed (.destroy handle)]
          (if destroyed
            ;; Wait for graceful exit
            (if (wait-for-exit handle default-kill-wait-ms)
              {:killed true :pid pid}
              ;; Still alive after timeout — force kill
              (do
                (.destroyForcibly handle)
                (wait-for-exit handle 500) ; Brief wait after force kill
                {:killed true :pid pid :forced true}))
            ;; Try forcible kill
            (do
              (.destroyForcibly handle)
              (wait-for-exit handle 500)
              {:killed true :pid pid :forced true})))
        {:killed false :pid pid :reason :not-running}))
    (catch Exception e
      {:killed false :pid pid :reason :error :message (ex-message e)})))

(defn port-listener-pids
  "PIDs of processes listening on TCP `port`, resolved via
   `lsof -t -i tcp:<port> -sTCP:LISTEN`.

   This is the port-ownership truth destroy-costume! trusts over recorded
   metadata: the process actually serving a costume's debug port, whatever
   pid the meta file remembers (sl-7q7w).

   Returns a vector of distinct pids (longs). Empty when nothing listens on
   the port, or when the lookup itself is unavailable (no lsof) — callers
   needing liveness must corroborate with `probe-cdp`.

   Examples:
   ```clojure
   (port-listener-pids 51235)
   ;; => [30906]
   ```"
  [port]
  (try
    (let [{:keys [exit out]} (shell/sh "lsof" "-t" "-i" (str "tcp:" port) "-sTCP:LISTEN")]
      (if (zero? exit)
        (->> (str/split-lines out)
             (map str/trim)
             (remove str/blank?)
             (map #(Long/parseLong %))
             (distinct)
             (vec))
        ;; lsof exits 1 when nothing matches — same answer as "no listener"
        []))
    (catch Exception _
      ;; lsof missing or lookup failed — unknown, not "dead"
      [])))

;; -----------------------------------------------------------------------------
;; Port Allocation
;; -----------------------------------------------------------------------------

(def ^:private max-port-tries
  "How many OS-assigned ports to try before giving up."
  10)

(defn- no-port-available-error
  "Build a :persistent/no-port-available error."
  [tries]
  {:errors [{:type :persistent/no-port-available
             :message (str "No free debug port found: " tries " port(s) the OS"
                           " assigned all answered as a Chrome debug endpoint")
             :data {:tries tries}}]})

(defn- os-free-port
  "A port the OS says is free on 127.0.0.1 right now (bind port 0, read
   it, close). Redefinable seam for tests."
  []
  (with-open [s (java.net.ServerSocket. 0 0 (java.net.InetAddress/getByName "127.0.0.1"))]
    (.getLocalPort s)))

(defn allocate-port
  "Find a debug port for a costume's Chrome (sl-mg0j).

   Asks the OS for a free port, and keeps it only if nothing answers a CDP
   probe there; up to `:max-tries` ports (default 10). It never starts at
   Chrome's well-known 9222: that is the port a developer's own Chrome
   opened for debugging takes, and a costume must never collide with or be
   mistaken for one. The port is recorded in the costume's meta for life.

   Options:
   - `:max-tries` — OS-assigned ports to try (default: 10)

   Returns:
   - Success: port number (integer)
   - Error: `{:errors [{:type :persistent/no-port-available ...}]}`

   Examples:
   ```clojure
   (allocate-port)
   ;; => 51234
   ```"
  ([]
   (allocate-port {}))
  ([{:keys [max-tries] :or {max-tries max-port-tries}}]
   (loop [i 0]
     (if (>= i max-tries)
       (no-port-available-error max-tries)
       (let [port (os-free-port)]
         (if (= :dead (:status (probe-cdp port {:timeout-ms 100})))
           port
           (recur (inc i))))))))
