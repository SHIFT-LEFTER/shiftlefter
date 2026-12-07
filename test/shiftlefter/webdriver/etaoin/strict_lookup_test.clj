(ns shiftlefter.webdriver.etaoin.strict-lookup-test
  "sl-jmks, ruling A (strict everywhere), the WebDriver half without a browser:
   every single-element op of the Etaoin adapter finds its element with Find
   Elements and refuses two (`:browser/ambiguous-target`), acts on exactly one,
   and on none lets the driver's own `no such element` through. The counts
   (`element-count`) still count every match. etaoin's calls are redefined;
   the adapter's own code runs."
  (:require [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.stepdefs.browser :as sb]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(def ^:private q {:q {:css ".twin"}})

(defn- browser [] (eb/->EtaoinBrowser {:session "s"} (atom [])))

(defn- with-matches
  "Run `f` with Find Elements answering `ids`; returns [result-or-ex calls]."
  [ids f]
  (let [calls (atom [])]
    (with-redefs [eta/query-all (fn [_ q*] (swap! calls conj [:find-elements q*]) ids)
                  ;; sl-lph6: a separate Find Element CAN succeed — the
                  ;; race this double stands for (two rendered between the
                  ;; calls); the adapter must never make it.
                  eta/query (fn [_ q*] (swap! calls conj [:find-element q*]) "first-of-two")
                  eta/click-el (fn [_ el] (swap! calls conj [:click-el el]))
                  eta/get-element-text-el (fn [_ el] (swap! calls conj [:text-el el]) "t")
                  eta/displayed-el? (fn [_ el] (swap! calls conj [:displayed-el el]) true)
                  eta/enabled-el? (fn [_ el] (swap! calls conj [:enabled-el el]) true)]
      [(try (f) (catch clojure.lang.ExceptionInfo e e)) @calls])))

(deftest two-matches-are-refused-on-every-single-element-op
  (doseq [[op f] [[:click! #(bp/click! (browser) q)]
                  [:get-text #(bp/get-text (browser) q)]
                  [:visible? #(bp/visible? (browser) q)]
                  [:enabled? #(bp/enabled? (browser) q)]]]
    (testing (name op)
      (let [[r calls] (with-matches ["e1" "e2"] f)]
        (is (errors/ambiguous-target? r) (pr-str r))
        (is (= 2 (:count (ex-data r))))
        (is (= op (:op (ex-data r))))
        (is (= [[:find-elements {:css ".twin"}]] calls) "one Find Elements, nothing acted on")))))

(deftest one-match-acts-on-it-with-no-extra-round-trip
  (let [[_ calls] (with-matches ["e1"] #(bp/click! (browser) q))]
    (is (= [[:find-elements {:css ".twin"}] [:click-el "e1"]] calls)
        "Find Elements + the op — the same two calls as etaoin's Find Element + click")))

(deftest no-match-is-a-driver-shaped-no-such-element-from-the-one-answer
  ;; sl-lph6 (Warden 0.5.8): no second Find Element, so nothing rendered
  ;; between the two calls can reach the op unchecked.
  (doseq [[op f] [[:click! #(bp/click! (browser) q)]
                  [:get-text #(bp/get-text (browser) q)]
                  [:enabled? #(bp/enabled? (browser) q)]]]
    (testing (name op)
      (let [[r calls] (with-matches [] f)]
        (is (= "no such element" (errors/webdriver-error-code r)) "absence reads as the W3C code")
        (is (errors/transient-dom-error? r) "retryable: the step looks again")
        (is (= [[:find-elements {:css ".twin"}]] calls) "one Find Elements; no Find Element, no action"))))
  (testing "visible? keeps false-on-absence"
    (let [[r calls] (with-matches [] #(bp/visible? (browser) q))]
      (is (false? r))
      (is (= [[:find-elements {:css ".twin"}]] calls)))))

(deftest an-element-that-renders-on-a-later-poll-is-found
  ;; Tower's condition on sl-lph6: the zero-match throw is a not-yet, so the
  ;; step's own poll (the verification retry on the deadline substrate)
  ;; looks again and acts on the one element once it is there.
  (let [answers (atom [[] [] ["e1"]])
        calls (atom [])]
    (with-redefs [eta/query-all (fn [_ q*] (swap! calls conj [:find-elements q*])
                                  (let [a (first @answers)] (swap! answers #(if (next %) (rest %) %)) a))
                  eta/query (fn [_ _] (throw (ex-info "must not Find Element" {})))
                  eta/get-element-text-el (fn [_ el] (swap! calls conj [:text-el el]) "ready")]
      (binding [sb/*retry-timeout-ms* 2000]
        (is (= "ready" (#'sb/with-retry {} #(bp/get-text (browser) q)))))
      (is (= [[:find-elements {:css ".twin"}] [:find-elements {:css ".twin"}]
              [:find-elements {:css ".twin"}] [:text-el "e1"]]
             @calls)))))

(deftest a-handle-is-acted-on-directly
  (let [[_ calls] (with-matches ["e1" "e2"] #(bp/click! (browser) {:el "h"}))]
    (is (= [[:click-el "h"]] calls) "a located handle is one element by construction")))

(deftest the-count-still-counts-every-match
  (let [[r _] (with-matches ["e1" "e2"] #(bp/element-count (browser) q))]
    (is (= 2 r))))

(deftest an-ambiguous-drag-end-is-refused-naming-that-end
  ;; sl-innr: the refusal carries the END that matched two as its :target
  (let [from {:q {:css ".card"}} to {:q {:css ".lane"}}
        calls (atom [])]
    (with-redefs [eta/query-all (fn [_ q*] (swap! calls conj [:find-elements q*])
                                  (if (= q* {:css ".lane"}) ["l1" "l2" "l3"] ["c1"]))
                  eta/perform-actions (fn [& _] (swap! calls conj [:drag]))]
      (let [r (try (bp/drag-to! (browser) from to) (catch clojure.lang.ExceptionInfo e e))]
        (is (errors/ambiguous-target? r))
        (is (= to (:target (ex-data r))) "the TARGET end, not the source")
        (is (= 3 (:count (ex-data r))))
        (is (not-any? #(= [:drag] %) @calls) "nothing was dragged")))))

(deftest an-option-is-chosen-by-its-exact-label-or-value
  ;; sl-urgg: the XPath the adapter asks, and its literal for every quote mix
  (is (= ".//option[@value='Red' or (@label and @label='Red') or (not(@label) and normalize-space(.)='Red')]"
         (eb/option-xpath "Red")))
  (is (re-find #"@value=\"Bob's\"" (eb/option-xpath "Bob's")))
  (is (re-find #"@value='say \"hi\"'" (eb/option-xpath "say \"hi\"")))
  (is (re-find #"@value=concat\('it', \"'\", 's \"x\"'\)" (eb/option-xpath "it's \"x\"")))
  (testing "select! asks that XPath from the select, never :fn/has-text"
    (let [asked (atom nil)]
      (with-redefs [eta/query-all (fn [_ _] ["sel"])
                    eta/click-el (fn [& _] nil)
                    eta/js-execute (fn [& _] [false false])
                    eta/query-from (fn [_ _ q] (reset! asked q) "opt")]
        (bp/select! (browser) {:q {:css "#colour"}} "Red")
        (is (= {:xpath (eb/option-xpath "Red")} @asked))))))
