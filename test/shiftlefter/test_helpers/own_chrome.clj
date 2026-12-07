(ns shiftlefter.test-helpers.own-chrome
  "A Chrome a live test starts for itself, to attach to (sl-xh38, sl-9cjbd):
   headless, on a fresh temp profile, its debug port one the OS handed out
   and never 9222-9299. It is stopped through its own `Process` and by
   nothing else: no lookup by name, no port scan. A non-Google build gets
   --use-mock-keychain so no keychain dialog reaches the screen."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.string :as str]
            [shiftlefter.browser.chrome :as chrome]))

(defn free-port
  "A free port from the OS, outside 9222-9299 (the range a person's own
   debugging sessions conventionally use)."
  []
  (let [p (with-open [s (java.net.ServerSocket. 0)] (.getLocalPort s))]
    (if (<= 9222 p 9299) (recur) p)))

(defn start!
  "A headless Chrome with its debug port open, on a fresh profile folder,
   showing `url`; `flags` are more command-line switches. Returns
   {:process Process :port n :profile dir}."
  ([url] (start! url []))
  ([url flags]
   (let [bin (str (chrome/find-binary))
         port (free-port)
         profile (str (fs/create-temp-dir {:prefix "sl-own-chrome-profile-"}))
         args (cond-> (into [bin "--headless=new"
                             (str "--remote-debugging-port=" port)
                             (str "--user-data-dir=" profile)
                             "--no-first-run" "--no-default-browser-check"]
                            flags)
                (not (str/includes? bin "/Google Chrome.app/")) (conj "--use-mock-keychain")
                true (conj url))
         process (.start (doto (ProcessBuilder. ^java.util.List args)
                           (.redirectErrorStream true)
                           (.redirectOutput java.lang.ProcessBuilder$Redirect/DISCARD)))]
     {:process process :port port :profile profile})))

(defn cdp-get
  "The parsed JSON at `path` on the debug port, or nil when nobody answers."
  [port path]
  (try (json/parse-string (slurp (str "http://127.0.0.1:" port path)) true)
       (catch java.io.IOException _ nil)))

(defn wait-for
  "`(f)` polled until truthy or `ms` have passed; its last value."
  [ms f]
  (let [deadline (+ (System/currentTimeMillis) ms)]
    (loop []
      (or (f)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 100)
            (recur))))))

(defn stop!
  "Stop the Chrome `start!` returned: its own Process, then its profile
   folder once the process is gone."
  [{:keys [^Process process profile]}]
  (.destroy process)
  (when-not (.waitFor process 10 java.util.concurrent.TimeUnit/SECONDS)
    (.destroyForcibly process)
    (.waitFor process 10 java.util.concurrent.TimeUnit/SECONDS))
  (when-not (.isAlive process)
    (fs/delete-tree profile)))
