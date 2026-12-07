(ns shiftlefter.stepdefs.windows-frames-e2e-test
  "The live suite for sl-zpau on the fixture `:timers` and `:frames` pages,
   both backends, through the real stepdefs: the three switching steps
   become true on Playwright. Five ruled cases — a second window read,
   switching back, a window opened from a timer, a nested frame, back to
   the main frame — plus the loud failure from a closed window and the
   recovery from it (`switches to the next window` → the FIRST window on
   both backends). Three windows, not two, so the order is observable: the
   same creation order on both backends, reconstructed on WebDriver (the
   errata entry sl-zpau; the marker is at the assertion). Gated like every
   live test."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [etaoin.api :as eta]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.frames]
            [shiftlefter.demo.fixture.timers]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- invoke-step
  "Invoke the stepdef `text` binds with the engine's capture normalization
   (browser_test's helper, repeated)."
  [text ctx]
  (let [stepdef (find-stepdef text)
        _ (when-not stepdef (throw (ex-info (str "no stepdef binds: " text) {})))
        matcher (re-matcher (:pattern stepdef) text)
        _ (.matches matcher)
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        normalized (bindings/normalize-captures raw kinds ctx)
        _ (when-let [err (:error normalized)] (throw (ex-info (:message err) err)))
        captures (:ok normalized)
        args (if (= (:arity stepdef) (inc (count captures)))
               (into [ctx] captures)
               captures)]
    (apply (:fn stepdef) args)))

(defn- ctx-for [browser base-url adapter]
  (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
      (cap/assoc-run-interfaces
       {:web {:type :web :adapter adapter :config {:base-url base-url}}})))

(defn- url-path
  "The path of an absolute address (java.net.URI, raw)."
  [url]
  (.getRawPath (java.net.URI. (str url))))

(defn- path-of [browser] (url-path (bp/get-url browser)))

(defn- timed
  "Run `f`; [outcome elapsed-ms], outcome :ok or the exception's message."
  [f]
  (let [t0 (System/nanoTime)
        outcome (try (f) :ok (catch Throwable t (or (ex-message t) (str (class t)))))]
    [outcome (/ (- (System/nanoTime) t0) 1e6)]))

;; -----------------------------------------------------------------------------
;; Windows: three of them, cycling, a closed one, the recovery
;; -----------------------------------------------------------------------------

(defn- windows-settled
  "`list-windows` once at least `n` are listed, polling up to 3 s: a window
   a click opens is not always listed the instant the click returns."
  [browser n]
  (let [deadline (+ (System/currentTimeMillis) 3000)]
    (loop []
      (let [ws (bp/list-windows browser)]
        (if (or (<= n (count ws)) (> (System/currentTimeMillis) deadline))
          ws
          (do (Thread/sleep 100) (recur)))))))

(defn- check-windows [{:keys [browser base-url]} adapter]
  (let [ctx (ctx-for browser base-url adapter)]
    (is (= "/timers" (path-of browser)))
    (bp/click! browser {:q {:css "#open-popup"}})
    (bp/click! browser {:q {:css "#open-popup"}})
    (let [ws (windows-settled browser 3)
          detailed (bp/list-windows browser {:details? true})
          order (mapv :title detailed)
          paths (mapv (comp url-path :url) detailed)]
      (testing "list-windows: three windows, exactly one current, opaque handles, no details by default"
        (is (= 3 (count ws)) (pr-str (mapv #(dissoc % :handle) ws)))
        (is (= 1 (count (filter :current? ws))))
        (is (true? (:current? (first ws))) "the first window listed is the one the session was born with")
        (is (every? #(some? (:handle %)) ws))
        (is (not-any? #(contains? % :url) ws) "no address without asking")
        (is (= #{"/timers" "/timers/popup/1" "/timers/popup/2"} (set paths)))
        (is (= "Timers" (first order)))
        (is (= "/timers" (path-of browser)) "asking for details left the session where it was"))
      ;; errata sl-zpau: Playwright lists pages in creation order;
      ;; ChromeDriver reports the first window, then the others newest
      ;; first, and the WebDriver adapter reconstructs creation order from
      ;; that (`remembered-window-order`) — these two clicks before one read
      ;; are the burst case. The SAME sequence on both backends, asserted:
      ;; a driver that reports otherwise turns this red.
      (println (str "[sl-zpau] " (name adapter) " window order: " (pr-str order)))
      (is (= ["Timers" "Popup 1" "Popup 2"] order)
          "creation order on both backends, a burst of two included")
      (testing "next-window walks the listed order: second, third, then wraps to the first"
        (doseq [i [1 2 0]]
          (invoke-step ":alice switches to the next window" ctx)
          (is (map? (invoke-step (str ":alice should be on '" (paths i) "'") ctx))
              (str "entry " i " of the listed order"))
          (when (pos? i)
            (is (map? (invoke-step (str ":alice should see {:id \"heading\"} with text '" (order i) "'") ctx))))))
      (is (map? (invoke-step ":alice should see {:id \"status\"} with text 'opened 2'" ctx))
          "back on the first window: its own content")
      (testing "a closed current window fails every other step loudly, and next is the recovery to the FIRST window"
        (invoke-step ":alice switches to the next window" ctx)
        (is (map? (invoke-step (str ":alice should be on '" (paths 1) "'") ctx)))
        (bp/click! browser {:q {:css "#close"}})
        (Thread/sleep 300)
        (doseq [text [":alice should see {:id \"heading\"}"
                      ":alice should see {:id \"heading\"} with text 'Popup'"]]
          (let [[outcome ms] (timed #(invoke-step text ctx))]
            (is (not= :ok outcome) (str text " fails from the closed window"))
            (is (< ms 2500.0) (str text " failed at once, not at the poll's end (" (long ms) " ms)"))
            (is (re-find #"switch to another window" (str outcome))
                (str text " names the way out: " outcome))))
        (invoke-step ":alice switches to the next window" ctx)
        (is (map? (invoke-step ":alice should be on '/timers'" ctx)) "the recovery lands on the first window")
        (is (= 2 (count (bp/list-windows browser))) "the closed window is gone from the list")))))

(deftest ^:e2e windows-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"}
                    (fn [world] (check-windows world :etaoin)))))

(deftest ^:e2e windows-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright}
                    (fn [world] (check-windows world :playwright)))))

;; -----------------------------------------------------------------------------
;; A window opened from a timer (the window half of sl-fgh0)
;; -----------------------------------------------------------------------------

(defn- check-timer-window [{:keys [browser base-url]} adapter]
  (let [ctx (ctx-for browser base-url adapter)]
    (bp/click! browser {:q {:css "#open-later"}})
    ;; 700 ms with nothing reaching the driver: the window opens meanwhile.
    (Thread/sleep 700)
    (testing "next-window sees the window the page opened after the click returned"
      (invoke-step ":alice switches to the next window" ctx)
      (is (map? (invoke-step ":alice should be on '/timers/popup/later'" ctx)))
      (is (map? (invoke-step ":alice should see {:id \"heading\"} with text 'Popup later'" ctx))))))

(deftest ^:e2e timer-window-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"}
                    (fn [world] (check-timer-window world :etaoin)))))

(deftest ^:e2e timer-window-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright}
                    (fn [world] (check-timer-window world :playwright)))))

;; -----------------------------------------------------------------------------
;; Frames: nested, and back to the main frame
;; -----------------------------------------------------------------------------

(defn- check-frames [{:keys [browser base-url]} adapter]
  (let [ctx (ctx-for browser base-url adapter)]
    (is (map? (invoke-step ":alice should see {:id \"top\"} with text 'Top'" ctx)))
    (testing "inside the outer frame: its content, not the top's"
      (invoke-step ":alice switches to frame {:id \"outer\"}" ctx)
      (is (map? (invoke-step ":alice should see {:id \"middle\"} with text 'Outer'" ctx)))
      (is (map? (invoke-step ":alice should not see {:id \"top\"}" ctx))))
    (testing "one level deeper, relative to the outer frame"
      (invoke-step ":alice switches to frame {:id \"inner\"}" ctx)
      (is (map? (invoke-step ":alice should see {:id \"deep\"} with text 'Inner'" ctx)))
      (is (map? (invoke-step ":alice should not see {:id \"middle\"}" ctx))))
    (testing "the address and title are the page's, from any frame"
      (is (map? (invoke-step ":alice should be on '/frames'" ctx)))
      (is (map? (invoke-step ":alice should see the title 'Frames'" ctx))))
    (testing "back to the main frame"
      (invoke-step ":alice switches to the main frame" ctx)
      (is (map? (invoke-step ":alice should see {:id \"top\"} with text 'Top'" ctx)))
      (is (map? (invoke-step ":alice should not see {:id \"deep\"}" ctx))))))

(deftest ^:e2e frames-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:frames] :path "/frames"}
                    (fn [world] (check-frames world :etaoin)))))

(deftest ^:e2e frames-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:frames] :path "/frames" :adapter :playwright}
                    (fn [world] (check-frames world :playwright)))))

;; -----------------------------------------------------------------------------
;; sl-eo0v (a): the frame after a navigation — the Chair 11-24 23:05, option 1
;; -----------------------------------------------------------------------------

(defn- polled
  "Invoke `text` until it passes or 3 s pass: a click that navigates
   returns before the new document is there."
  [text ctx]
  (let [deadline (+ (System/currentTimeMillis) 3000)]
    (loop []
      (let [r (try (invoke-step text ctx) (catch Throwable t t))]
        (if (or (not (instance? Throwable r)) (> (System/currentTimeMillis) deadline))
          r
          (do (Thread/sleep 100) (recur)))))))

(defn- check-frame-after-navigation [{:keys [browser base-url]} adapter]
  (let [ctx (ctx-for browser base-url adapter)
        fresh! (fn []
                 (bp/open-to! browser (str base-url "/frames/checkout"))
                 (invoke-step ":alice switches to the main frame" ctx)
                 (is (map? (polled ":alice should see {:id \"checkout\"} with text 'Checkout'" ctx)))
                 (invoke-step ":alice switches to frame {:id \"payment\"}" ctx)
                 (is (map? (polled ":alice should see {:id \"card\"} with text 'Card'" ctx))))]
    (testing "the Warden's case: the payment frame's submit navigates the whole page; the next step reads the new page"
      (fresh!)
      (invoke-step ":alice clicks {:id \"pay-now\"}" ctx)
      (is (map? (polled ":alice should see {:id \"confirmation\"} with text 'Confirmation'" ctx))
          "back at the top-level document, as WebDriver resets to it")
      (is (map? (invoke-step ":alice should be on '/frames/confirmation'" ctx))))
    (testing "a script inside the frame navigates the whole page (top.location): the next step reads the new page (sl-scrc)"
      (fresh!)
      (invoke-step ":alice clicks {:id \"pay-by-script\"}" ctx)
      (is (map? (polled ":alice should see {:id \"confirmation\"} with text 'Confirmation'" ctx))
          "the top-level document is read")
      (is (map? (invoke-step ":alice should not see {:id \"card\"}" ctx))
          "and so the old frame's card is not seen — after reading the new page, not by looking nowhere"))
    (when (= :etaoin adapter)
      (testing "WebDriver underneath (sl-scrc, Tower's C2): in the dead frame, before any script runs, Find Elements answers [] even for *; the adapter's lookup reads the new page"
        (fresh!)
        (let [d (:driver browser)]
          (eta/click-el d (first (eta/query-all d {:id "pay-now"})))
          (Thread/sleep 1500)
          (is (= [] (vec (eta/query-all d {:css "*"}))) "the driver's own answer in the dead frame")
          (is (= 1 (bp/element-count browser {:q {:id "confirmation"}})) "one check, then the new page")
          (is (pos? (count (eta/query-all d {:css "*"}))) "and the driver is at the top now"))))
    (testing "a navigation inside the frame stays in the frame"
      (fresh!)
      (invoke-step ":alice clicks {:id \"next-step\"}" ctx)
      (is (map? (polled ":alice should see {:id \"step-two\"} with text 'Step two'" ctx)) "the frame's new document")
      (is (map? (invoke-step ":alice should not see {:id \"checkout\"}" ctx)) "still inside the frame"))
    (testing "a frame removed by script, no navigation: the step fails on both"
      (fresh!)
      (invoke-step ":alice clicks {:id \"leave\"}" ctx)
      (Thread/sleep 300)
      (let [[outcome _] (timed #(invoke-step ":alice should see {:id \"card\"}" ctx))]
        (is (not= :ok outcome) "WebDriver: no such frame; Playwright: :browser/frame-detached")
        (when (= :playwright adapter)
          (is (re-find #"the frame you switched to is gone" (str outcome)) (str outcome)))))))

(deftest ^:e2e frame-after-navigation-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:frames] :path "/frames/checkout"}
                    (fn [world] (check-frame-after-navigation world :etaoin)))))

(deftest ^:e2e frame-after-navigation-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:frames] :path "/frames/checkout" :adapter :playwright}
                    (fn [world] (check-frame-after-navigation world :playwright)))))
