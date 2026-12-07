(ns shiftlefter.intent.identity-test
  "The pure half of the identity check (sl-37b2): load validation, the
   compare matrix (either key; MISSING == DIFFERENT; whitespace), the three
   read outcomes, and the per-step lift rule. No browser."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.intent.identity :as id]))

(deftest validate-declaration-matrix
  (testing "undeclared and valid declarations are clean"
    (is (nil? (id/validate-declaration {:bindings {:web {:css "x"}}})))
    (is (nil? (id/validate-declaration {:role "button" :name "Place order"})))
    (is (nil? (id/validate-declaration {:role "textbox"})))
    (is (nil? (id/validate-declaration {:name "Email address"}))))
  (testing "a role outside the closed WAI-ARIA set is loud, with a did-you-mean"
    (let [e (id/validate-declaration {:role "buton"})]
      (is (= :intent/invalid-role (:type e)))
      (is (re-find #"did you mean \"button\"" (:message e)))))
  (testing "the no-role spellings cannot be declared (they mean absence)"
    (is (= :intent/invalid-role (:type (id/validate-declaration {:role "generic"}))))
    (is (= :intent/invalid-role (:type (id/validate-declaration {:role "none"}))))
    (is (= :intent/invalid-role (:type (id/validate-declaration {:role :button})))))
  (testing "a blank or non-string name is loud"
    (is (= :intent/invalid-name (:type (id/validate-declaration {:name "  "}))))
    (is (= :intent/invalid-name (:type (id/validate-declaration {:name 7}))))))

(deftest declaration-is-normalized
  (is (nil? (id/declaration {:bindings {}})))
  (is (= {:role "button"} (id/declaration {:role "button"})))
  (is (= {:name "Place order"} (id/declaration {:name "  Place \n order "})))
  (is (= {:role "link" :name "Back"} (id/declaration {:role "link" :name "Back"}))))

(deftest compare-matrix
  (let [both {:role "button" :name "Place order"}
        cmp (fn [declared live] (id/compare-identity "Checkout.submit" :web declared live))]
    (testing "confirmed: exact after whitespace normalization, image folds to img"
      (is (nil? (cmp both {:role "button" :name "Place order"})))
      (is (nil? (cmp both {:role "button" :name " Place   order\n"})))
      (is (nil? (cmp {:role "img"} {:role "image" :name "Logo"}))))
    (testing "either key suffices: only the declared keys are compared"
      (is (nil? (cmp {:role "button"} {:role "button" :name "whatever"})))
      (is (nil? (cmp {:name "Place order"} {:role "link" :name "Place order"}))))
    (testing "drift: a declared key reads a different live value"
      (let [f (cmp both {:role "button" :name "Submit order"})]
        (is (= :identity/drift (:type f)))
        (is (= {:role "button" :name "Submit order"} (:found f)))
        (is (= "Checkout.submit: declared button \"Place order\", found button \"Submit order\""
               (:message f))))
      (is (= :identity/drift (:type (cmp {:role "button"} {:role "link" :name "Place order"})))))
    (testing "MISSING == DIFFERENT: the absence pair under a declaration is a finding"
      (let [f (cmp both {:role "generic" :name ""})]
        (is (= :identity/missing (:type f)))
        (is (= {:role nil :name nil} (:found f)))
        (is (= "Checkout.submit: declared button \"Place order\", found no role, no accessible name"
               (:message f))))
      (is (= :identity/missing (:type (cmp {:name "Place order"} {:role "button" :name nil}))))
      (is (= :identity/missing (:type (cmp both {:role "none" :name "Place order"})))))
    (testing "name comparison is case-sensitive (exact, not fuzzy)"
      (is (= :identity/drift (:type (cmp {:name "Place order"} {:role "button" :name "place order"})))))))

(deftest unicode-whitespace-and-zero-width-characters-never-decide-identity
  ;; sl-azgh (b), Warden I11: the normalizer was ASCII-whitespace only, so a
  ;; no-break space or a zero-width character was a drift whose message
  ;; showed two identical-looking strings, and :name of a lone NBSP passed
  ;; the non-blank check.
  (let [cmp (fn [declared live] (id/compare-identity "Checkout.submit" :web declared live))]
    (testing "Unicode White_Space is whitespace"
      (doseq [sp [" " " " " " "　" " " "\u0085" " "]]
        (is (nil? (cmp {:name "Place order"} {:role "button" :name (str "Place" sp "order")}))
            (pr-str sp))
        (is (= "Place order" (id/normalize-name (str sp "Place" sp sp "order" sp))) (pr-str sp))))
    (testing "zero-width characters are dropped (J2: all five)"
      (doseq [zw ["​" "‌" "‍" "⁠" "﻿"]]
        (is (nil? (cmp {:name "Place order"} {:role "button" :name (str "Pla" zw "ce order" zw)}))
            (pr-str zw))))
    (testing "a real difference is still a drift"
      (is (= :identity/drift
             (:type (cmp {:name "Place order"} {:role "button" :name "Place orders"}))))))
  (testing "a name of only invisible characters is blank, refused at load"
    (doseq [nm [" " "​" " ​　" "﻿"]]
      (is (= :intent/invalid-name (:type (id/validate-declaration {:name nm}))) (pr-str nm))
      (is (nil? (id/normalize-name nm)) (pr-str nm)))))

(deftest outcomes-to-findings
  (let [d {:role "button" :name "Place order"}
        out (fn [o] (id/outcome->finding "Checkout.submit" :web d o))]
    (is (nil? (out {:outcome :read :role "button" :name "Place order"})) "confirmed")
    (is (= :identity/drift (:type (out {:outcome :read :role "button" :name "Pay"}))))
    (testing ":absent is unverified with the not-found reason (lifted only on a passing step)"
      (let [f (out {:outcome :absent})]
        (is (= :identity/unverified (:type f)))
        (is (= :not-found-at-read (:reason f)))))
    (testing ":unverified carries the reader's reason into the message"
      (let [f (out {:outcome :unverified :reason "element stale at read time"})]
        (is (= :identity/unverified (:type f)))
        (is (= "Checkout.submit: identity unverified — element stale at read time" (:message f)))))
    (testing "an unknown outcome shape is unverified, never confirmed"
      (is (= :identity/unverified (:type (out {:outcome :bogus}))))
      (is (= :identity/unverified (:type (out nil)))))))

(deftest lift-rule-last-record-per-ref
  (let [absent (id/outcome->finding "A.x" :web {:role "button"} {:outcome :absent})
        drift (id/outcome->finding "A.x" :web {:role "button"} {:outcome :read :role "link" :name ""})
        stale (id/outcome->finding "A.x" :web {:role "button"} {:outcome :unverified :reason "stale"})
        ok (id/confirmed "A.x" :web)]
    (testing "nothing recorded → nil (undeclared steps stay byte-identical)"
      (is (nil? (id/lift-findings [] :passed))))
    (testing "confirmed lifts nothing"
      (is (nil? (id/lift-findings [ok] :passed))))
    (testing "a verify step: early absent polls are superseded by the final confirmed poll"
      (is (nil? (id/lift-findings [absent absent ok] :passed))))
    (testing "late render: final pre-read absent and the op passed → unverified lifted"
      (is (= [absent] (id/lift-findings [absent] :passed))))
    (testing "final pre-read absent and the op failed → the op's error is the truth, no entry"
      (is (nil? (id/lift-findings [absent] :failed))))
    (testing "drift lifts whatever the status; stale lifts whatever the status"
      (is (= [drift] (id/lift-findings [ok drift] :passed)))
      (is (= [stale] (id/lift-findings [stale] :failed))))
    (testing "two refs keep first-seen order, each decided by its own last record"
      (let [b-drift (id/outcome->finding "B.y" :web {:name "Go"} {:outcome :read :role "button" :name "Stop"})]
        (is (= [b-drift] (id/lift-findings [absent b-drift ok] :passed)))
        (is (= [drift b-drift] (id/lift-findings [drift b-drift] :failed)))))))

(deftest aggregate-and-format-for-the-run-channel
  (let [drift (id/outcome->finding "Checkout.submit" :web {:role "button" :name "Place order"}
                                   {:outcome :read :role "button" :name "Pay now"})
        stale (id/outcome->finding "Checkout.submit" :web {:role "button"} {:outcome :unverified :reason "element stale at read time"})
        steps [{:identity-findings [drift]} {} {:identity-findings [drift stale]} {:identity-findings [drift]}]
        lints (id/aggregate-findings steps)]
    (testing "one entry per ref/type/reason, first-seen order, occurrences counted"
      (is (= [[:identity/drift "Checkout.submit" 3] [:identity/unverified "Checkout.submit" 1]]
             (mapv (juxt :type :ref :occurrences) lints))))
    (testing "the console line carries the verb, the message and the count"
      (is (= "identity drift for Checkout.submit: declared button \"Place order\", found button \"Pay now\" (3 occurrences)"
             (id/format-lint (first lints))))
      (is (= "identity unverified for Checkout.submit: identity unverified — element stale at read time (1 occurrence)"
             (id/format-lint (second lints)))))
    (testing "no findings → empty (clean runs add nothing)"
      (is (= [] (id/aggregate-findings [{} {:identity-findings nil}]))))))
