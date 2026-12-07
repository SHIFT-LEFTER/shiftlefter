(ns shiftlefter.webdriver.etaoin.fill-semantics-test
  "fills = REPLACE, types = APPEND, clears = EMPTY on the WebDriver backend
   (sl-cjpk; the emptying is sl-uxa7's), proven on the wire sequence with
   etaoin's calls redefined. Emptying a field is one script call that says
   how (`keys`, `empty` or `driver`), then: real key presses (select-all
   chord, Backspace through the actions API) on a text control, with Element
   Clear only if the value survived them; nothing for an already empty one;
   Element Clear alone for everything else. `fill!` then sends keys; `clear!`
   stops there; `type!` is Element Send Keys alone. No browser."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [etaoin.keys :as k]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(def ^:private platform-reads
  "How many times the platform script ran (sl-havq), outside the call log
   so the logs below stay about the clear itself."
  (atom 0))

(defn- run-fill
  "Run `op` against a stub driver. `plan` is what the page's script answers
   for the field (\"keys\", \"empty\", \"driver\"); `value-after-keys` is the
   element's value once the key presses are done. Returns the ordered call
   log; the script call is logged as [:plan]."
  [op value-after-keys & {:keys [target platform plan driver browser]
                          :or {target {:q {:css "#plain"}} platform "MacIntel" plan "keys"}}]
  (let [log (atom [])
        ;; sl-havq: the driver map Etaoin really produces — no platformName
        ;; (it keeps only the REQUESTED capabilities); the platform is the
        ;; BROWSER's answer to one script, `platform` here
        driver (or driver {:session "s"})
        browser (or browser (eb/make-etaoin-browser driver))]
    ;; sl-jmks: a query target is found with Find Elements (one element
    ;; expected), logged as the one [:query q] it replaces
    (with-redefs [eta/query-all (fn [_ q] (swap! log conj [:query q]) ["el-1"])
                  eta/query (fn [_ q] (swap! log conj [:query q]) "el-1")
                  eta/clear-el (fn [_ el] (swap! log conj [:clear-el el]))
                  eta/get-element-value-el (fn [_ el] (swap! log conj [:value el]) value-after-keys)
                  eta/fill-el (fn [_ el text] (swap! log conj [:fill-el el text]))
                  eta/fill (fn [_ q text] (swap! log conj [:fill q text]))
                  eta/js-execute (fn [_ script & _]
                                   (if (= script eb/platform-js)
                                     (do (swap! platform-reads inc) platform)
                                     (do (is (str/includes? script "activeElement")
                                             "the other script is the plan: it checks the field took the focus")
                                         (swap! log conj [:plan])
                                         plan)))
                  eta/el->ref (fn [el] {:ref el})
                  eta/perform-actions (fn [_ input & _] (swap! log conj [:actions (mapv (juxt :type :value) (:actions input))]))
                  eta/release-actions (fn [_] (swap! log conj [:release]))]
      (op browser target))
    @log))

(def ^:private mac-select-all-then-backspace
  [:actions [["keyDown" k/command] ["keyDown" "a"] ["keyUp" "a"] ["keyUp" k/command]
             ["keyDown" k/backspace] ["keyUp" k/backspace]]])

(deftest fill-replaces-key-press-clear-then-send-keys
  (testing "a text control: one find, the plan, the key presses, the value
            read (empty: no Element Clear), Element Send Keys"
    (is (= [[:query {:css "#plain"}] [:plan] mac-select-all-then-backspace [:release]
            [:value "el-1"] [:fill-el "el-1" "new"]]
           (run-fill #(bp/fill! %1 %2 "new") "")))))

(deftest fill-on-a-handle-does-not-refind
  (is (= [[:plan] mac-select-all-then-backspace [:release] [:value "h"] [:fill-el "h" "new"]]
         (run-fill #(bp/fill! %1 %2 "new") "" :target {:el "h"}))))

(defn- first-key [log]
  (->> log (keep (fn [[k v]] (when (= :actions k) v))) first first))

(deftest the-select-all-key-follows-the-browsers-platform
  (testing "sl-havq: the BROWSER says where it runs, through one script —
            Command on macOS, Control anywhere else"
    (doseq [[platform key] [["macOS" k/command] ["MacIntel" k/command]
                            ["Linux" k/control-left] ["Linux x86_64" k/control-left]
                            ["Win32" k/control-left] ["Windows" k/control-left]
                            ["" k/control-left]]]
      (is (= ["keyDown" key] (first-key (run-fill #(bp/clear! %1 %2) "" :platform platform)))
          (pr-str platform))))
  (testing "the driver map is never read: a map saying mac, a browser saying Linux"
    (is (= ["keyDown" k/control-left]
           (first-key (run-fill #(bp/clear! %1 %2) "" :platform "Linux"
                                :driver {:session "s" :capabilities {:platformName "mac"}}))))))

(deftest the-platform-is-read-once-per-browser
  (let [browser (eb/make-etaoin-browser {:session "s"})]
    (reset! platform-reads 0)
    (run-fill #(bp/clear! %1 %2) "" :browser browser)
    (run-fill #(bp/fill! %1 %2 "x") "" :browser browser)
    (run-fill #(bp/clear! %1 %2) "" :browser browser)
    (is (= 1 @platform-reads) "three clears on one browser, one script")
    (testing "a fresh browser asks again"
      (run-fill #(bp/clear! %1 %2) "" :browser (eb/make-etaoin-browser {:session "t"}))
      (is (= 2 @platform-reads)))
    (testing "a browser that never clears never asks"
      (reset! platform-reads 0)
      (run-fill #(bp/clear! %1 %2) "x" :plan "driver")
      (is (= 0 @platform-reads)))))

(deftest element-clear-follows-when-the-value-survives-the-key-presses
  (testing "a page that put its value back (or swallowed the keys): the
            driver's Element Clear runs as well, then the send keys"
    (is (= [[:query {:css "#sticky"}] [:plan] mac-select-all-then-backspace [:release]
            [:value "el-1"] [:clear-el "el-1"] [:fill-el "el-1" "new"]]
           (run-fill #(bp/fill! %1 %2 "new") "sticky" :target {:q {:css "#sticky"}})))))

(deftest clears-is-the-same-emptying-without-the-send-keys
  (testing "sl-uxa7: `clear!` is no longer the bare Element Clear"
    (is (= [[:query {:css "#plain"}] [:plan] mac-select-all-then-backspace [:release] [:value "el-1"]]
           (run-fill #(bp/clear! %1 %2) ""))))
  (testing "on a handle"
    (is (= [[:plan] mac-select-all-then-backspace [:release] [:value "h"]]
           (run-fill #(bp/clear! %1 %2) "" :target {:el "h"}))))
  (testing "an already empty text control: nothing is pressed, nothing cleared"
    (is (= [[:query {:css "#plain"}] [:plan]]
           (run-fill #(bp/clear! %1 %2) "" :plan "empty"))))
  (testing "a control that does not take typing (a date input, a read-only
            or disabled field, editable content, one that would not take the
            focus): the driver's Element Clear alone, as before — no key
            is pressed"
    (is (= [[:query {:css "#plain"}] [:plan] [:clear-el "el-1"]]
           (run-fill #(bp/clear! %1 %2) "x" :plan "driver")))
    (is (= [[:query {:css "#plain"}] [:plan] [:clear-el "el-1"] [:fill-el "el-1" "new"]]
           (run-fill #(bp/fill! %1 %2 "new") "x" :plan "driver")))))

(deftest type-appends-with-send-keys-only
  (testing "no clear, no value read — Element Send Keys on the query or the handle"
    ;; sl-jmks: the query is found strictly (Find Elements, one element), then
    ;; Element Send Keys on it — the same two W3C calls etaoin's fill makes
    (is (= [[:query {:css "#plain"}] [:fill-el "el-1" "more"]] (run-fill #(bp/type! %1 %2 "more") "irrelevant")))
    (is (= [[:fill-el "h" "more"]] (run-fill #(bp/type! %1 %2 "more") "irrelevant" :target {:el "h"})))))
