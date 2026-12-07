(ns shiftlefter.adapters.playwright-console-test
  "sl-lam0, no browser: the console buffer the Playwright backend's
   listeners fill, the text `capture-console` makes of it, and the listener
   wiring against the real BrowserContext interface.

   The live half (delivery timing, a page error, a popup, overflow, a whole
   run) is adapters.playwright-console-e2e-test."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.playwright :as playwright]
            [shiftlefter.webdriver.playwright.browser :as pw])
  (:import [java.lang.reflect InvocationHandler Proxy]))

(defn- entry [i] {:kind :console :level "log" :location "page.html:1:1" :text (str "line " i)})

;; -----------------------------------------------------------------------------
;; The buffer
;; -----------------------------------------------------------------------------

(deftest the-buffer-keeps-the-newest-and-counts-what-fell-off
  (let [buffer (pw/new-console-buffer)]
    (doseq [i (range 1 8)] (pw/buffer-console-entry! buffer (entry i) 5))
    (let [{:keys [entries dropped]} (pw/drain-console-buffer! buffer)]
      (is (= ["line 3" "line 4" "line 5" "line 6" "line 7"] (mapv :text entries))
          "oldest first; the two oldest fell off")
      (is (= 2 dropped)))))

(deftest a-drain-empties-the-buffer
  (let [buffer (pw/new-console-buffer)]
    (pw/buffer-console-entry! buffer (entry 1))
    (is (= 1 (count (:entries (pw/drain-console-buffer! buffer)))))
    (is (= {:entries [] :dropped 0} (pw/drain-console-buffer! buffer))
        "returns-and-clears: a second drain shares no line with the first, and the drop count starts over")))

(deftest a-browser-that-is-never-drained-holds-at-most-the-cap
  ;; The denials matrix's browsers buffer and are never drained to a file
  ;; (ruled, sl-lam0 groom 7). The cap is what bounds them.
  (let [buffer (pw/new-console-buffer)]
    (doseq [i (range (* 3 pw/console-buffer-cap))] (pw/buffer-console-entry! buffer (entry i)))
    (is (= pw/console-buffer-cap (count (:entries @buffer))))
    (is (= (* 2 pw/console-buffer-cap) (:dropped @buffer)))))

(deftest a-browser-made-without-a-buffer-drains-to-nothing
  ;; make-playwright-browser (tests, externally managed pages) attaches none.
  (is (= {:entries [] :dropped 0} (pw/drain-console-buffer! nil))))

;; -----------------------------------------------------------------------------
;; The captured text
;; -----------------------------------------------------------------------------

(deftest nothing-heard-is-nothing-captured
  (is (nil? (playwright/format-console {:entries [] :dropped 0 :cap 1000}))))

(deftest each-message-is-one-entry-in-the-webdriver-captures-shape
  (is (= (str "INFO console-api page.html:3:9 plain\n"
              "INFO console-api page.html:4:9 informed\n"
              "WARNING console-api page.html:5:9 warned\n"
              "SEVERE console-api page.html:6:9 errored\n"
              "DEBUG console-api page.html:7:9 debugged\n"
              "TRACE console-api page.html:8:9 traced")
         (playwright/format-console
          {:entries (for [[level text line] [["log" "plain" 3] ["info" "informed" 4]
                                             ["warning" "warned" 5] ["error" "errored" 6]
                                             ["debug" "debugged" 7] ["trace" "traced" 8]]]
                      {:kind :console :level level :location (str "page.html:" line ":9") :text text})
           :dropped 0 :cap 1000}))
      "Playwright's level words are mapped to the WebDriver capture's; one it has no word for is written as itself"))

(deftest an-uncaught-page-exception-is-marked-as-one
  (is (= "SEVERE page-error Error: boom\n    at page.html:9:1"
         (playwright/format-console
          {:entries [{:kind :page-error :text "Error: boom\n    at page.html:9:1"}]
           :dropped 0 :cap 1000}))))

(deftest drops-are-the-first-line
  (let [text (playwright/format-console {:entries [(entry 101) (entry 102)] :dropped 100 :cap 1000})]
    (is (= "DROPPED 100 earlier message(s): the buffer keeps the newest 1000"
           (first (str/split-lines text))))
    (is (= 3 (count (str/split-lines text)))))
  (testing "drops with nothing left to show still say so"
    (is (= "DROPPED 4 earlier message(s): the buffer keeps the newest 1000"
           (playwright/format-console {:entries [] :dropped 4 :cap 1000})))))

;; -----------------------------------------------------------------------------
;; The listeners, against the real interface
;; -----------------------------------------------------------------------------

(defn- proxy-of
  "A Proxy of the real Playwright interface `iface`; `(f method-name args)`
   answers each call."
  [^Class iface f]
  (Proxy/newProxyInstance (.getClassLoader iface) (into-array Class [iface])
                          (reify InvocationHandler
                            (invoke [_ _ m args] (f (.getName m) (vec args))))))

(deftest the-listeners-are-attached-to-the-context-and-never-throw
  (let [listeners (atom {})
        context (proxy-of com.microsoft.playwright.BrowserContext
                          (fn [method [consumer]]
                            (swap! listeners assoc method consumer)
                            nil))
        buffer (pw/new-console-buffer)]
    (#'pw/attach-console-listeners! context buffer)
    (is (= #{"onConsoleMessage" "onWebError"} (set (keys @listeners)))
        "the CONTEXT's console and page-error events — a tab the app opens is heard too")
    (testing "a console message is copied out as plain data"
      (.accept ^java.util.function.Consumer (@listeners "onConsoleMessage")
               (proxy-of com.microsoft.playwright.ConsoleMessage
                         (fn [method _] (case method "type" "warning" "text" "careful"
                                              "location" "page.html:2:3" nil))))
      (is (= [{:kind :console :level "warning" :location "page.html:2:3" :text "careful"}]
             (vec (:entries @buffer)))))
    (testing "a page error is copied out and marked"
      (.accept ^java.util.function.Consumer (@listeners "onWebError")
               (proxy-of com.microsoft.playwright.WebError
                         (fn [method _] (case method "error" "Error: boom" nil))))
      (is (= {:kind :page-error :text "Error: boom"} (last (:entries @buffer)))))
    (testing "an event that cannot be read (the browser is closing) is swallowed, not thrown into Playwright's dispatch"
      (let [before (count (:entries @buffer))]
        (.accept ^java.util.function.Consumer (@listeners "onConsoleMessage")
                 (proxy-of com.microsoft.playwright.ConsoleMessage
                           (fn [_ _] (throw (IllegalStateException. "target closed")))))
        (is (= before (count (:entries @buffer))))))))
