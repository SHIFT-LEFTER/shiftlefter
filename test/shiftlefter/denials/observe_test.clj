(ns shiftlefter.denials.observe-test
  "sl-5ns1 — one LOOK (S11): refusal kinds first in file order, THE GUARD,
   an in-place refusal over a visible landmark, address-only recognition,
   `:url-not` both ways, `:any-of`, controls never naming a page visit — all
   over a fake IBrowser whose address and visible elements the test sets.
   The live adapter edge is the e2e test's."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.denials.expectations :as expectations]
            [shiftlefter.denials.observe :as observe]
            [shiftlefter.intent.loader :as loader]))

(def ^:private intents
  (delay (:ok (loader/load-all-intents "test/fixtures/denials-project/sl/glossary/intents"))))

(defn- binding-of [region el]
  (:ok (loader/get-binding @intents region el :web)))

(defn fake-browser
  "A browser showing `url` with the elements in `visible` (a set of
   `[region el]`) visible; everything else absent. `disabled` (a set of
   `[region el]`) the browser reports not enabled (S16)."
  ([url visible] (fake-browser url visible #{}))
  ([url visible disabled]
   (let [q-set (set (map (fn [[r e]] (binding-of r e)) visible))
         d-set (set (map (fn [[r e]] (binding-of r e)) disabled))]
     #_{:clj-kondo/ignore [:missing-protocol-method]}
     (reify bp/IBrowser
       (get-url [_] url)
       (visible? [_ locator] (contains? q-set (:q locator)))
       (enabled? [_ locator]
         (if (contains? q-set (:q locator))
           (not (contains? d-set (:q locator)))
           (throw (ex-info "no such element" {:type :browser/no-such-element}))))
       (query-all [_ _scope _locator] [])))))

(deftest one-look-at-a-control-is-present-disabled-or-nothing
  ;; S16 (sl-tf6n): the backend's own `enabled?` on a visible control
  (let [state #(observe/control-state % @intents "Nav.admin-link" :web)]
    (is (= :present (state (fake-browser "http://h/admin" #{["Nav" "admin-link"]}))))
    (is (= :disabled (state (fake-browser "http://h/admin" #{["Nav" "admin-link"]} #{["Nav" "admin-link"]}))))
    (is (nil? (state (fake-browser "http://h/admin" #{}))) "not rendered: nothing, and enabled? is never asked")
    (is (nil? (state (fake-browser "http://h/admin" #{} #{["Nav" "admin-link"]}))) "disabled but not visible is nothing")))

(deftest element-classes-say-which-control-answers-they-accept
  (let [answers (observe/element-answers
                 {:data {:denial-classes {:denied/absent {:signatures {:web {:element-absent true}}}
                                          :denied/disabled {:signatures {:web {:element-disabled true}}}
                                          :denied/gone {:signatures {:web {:any-of [{:element-absent true} {:element-disabled true}]}}}
                                          :denied/redirect {:signatures {:web {:region-visible "Login"}}}}}})]
    (is (= {:denied/absent #{:absent} :denied/disabled #{:disabled} :denied/gone #{:absent :disabled}} answers)
        "a page class is not in the map")))

(def ^:private redirect {:class :denied/redirect :signature {:url-not :region :region-visible "Login"}})
(def ^:private forbidden {:class :denied/forbidden :signature {:region-visible "Forbidden"}})
(def ^:private absent {:class :denied/absent :signature {:element-absent true}})
(def ^:private short-login {:class :denied/to-login :signature {:region-visible "Login"}})

(defn- look
  ([browser page path classes] (look browser page path classes nil))
  ([browser page path classes base-url]
   (observe/look browser {:intents @intents :instance :web :base-url base-url
                          :page page :door-path path :classes classes})))

(deftest let-in-is-address-plus-landmark
  (testing "Admin at /admin with its landmark visible"
    (let [r (look (fake-browser "http://h/admin" #{["Admin" "user-table"]}) "Admin" "/admin" [redirect forbidden absent])]
      (is (= :let-in (:answer r)))
      (is (= :landmark (:grade r)))))
  (testing "the right address without the landmark is nothing yet"
    (is (nil? (:answer (look (fake-browser "http://h/admin" #{}) "Admin" "/admin" [redirect forbidden absent])))))
  (testing "the landmark on another address is nothing yet"
    (is (nil? (:answer (look (fake-browser "http://h/other" #{["Admin" "user-table"]}) "Admin" "/admin" [forbidden])))))
  (testing "an address-only page (Reports declares no landmark) recognizes on the address, the weaker grade"
    (let [r (look (fake-browser "http://h/reports?tab=1" #{}) "Reports" "/reports" [redirect forbidden])]
      (is (= :let-in (:answer r)))
      (is (= :address-only (:grade r))))))

(deftest refusal-kinds-are-tried-first-in-file-order
  (testing "the long form: the address left Admin and Login is showing"
    (is (= :denied/redirect
           (:answer (look (fake-browser "http://h/login" #{["Login" "submit"]}) "Admin" "/admin" [redirect forbidden])))))
  (testing "Login showing with its landmark but the address still on Admin is NOT the redirect kind"
    (is (nil? (:answer (look (fake-browser "http://h/admin" #{["Login" "submit"]}) "Admin" "/admin" [redirect])))))
  (testing "an in-place refusal over a visible landmark at the right address is the both-answer, never the refusal (Chair 11-22, sl-i5a2, superseding S11 part 2's \"the in-place refusal wins\")"
    (is (= {:landmark-and-refusal :denied/forbidden}
           (:answer (look (fake-browser "http://h/admin" #{["Admin" "user-table"] ["Forbidden" "notice"]})
                          "Admin" "/admin" [redirect forbidden])))))
  (testing "file order decides when two kinds match"
    (let [b (fake-browser "http://h/login" #{["Login" "submit"] ["Forbidden" "notice"]})]
      (is (= :denied/redirect (:answer (look b "Admin" "/admin" [redirect forbidden]))))
      (is (= :denied/forbidden (:answer (look b "Admin" "/admin" [forbidden redirect])))))))

(deftest the-guard-being-shown-page-p-is-never-a-refusal-of-p
  (testing "the short form on the visitor's own visit to Login: recognized, not refused"
    (let [r (look (fake-browser "http://h/login" #{["Login" "submit"]}) "Login" "/login" [short-login])]
      (is (= :let-in (:answer r)))))
  (testing "the same short form on a visit to Admin that landed on Login: the refusal"
    (is (= :denied/to-login
           (:answer (look (fake-browser "http://h/login" #{["Login" "submit"]}) "Admin" "/admin" [short-login])))))
  (testing "the long form never needed the guard: on Login the address has not left"
    (is (= :let-in (:answer (look (fake-browser "http://h/login" #{["Login" "submit"]}) "Login" "/login" [redirect]))))))

(deftest url-not-a-literal-prefix-and-any-of
  (testing ":url-not \"/prefix\" — the path must have left the prefix"
    (let [kind {:class :denied/out :signature {:url-not "/admin"}}]
      (is (nil? (:answer (look (fake-browser "http://h/admin/users" #{}) "Admin" "/admin" [kind]))))
      (is (= :denied/out (:answer (look (fake-browser "http://h/home" #{}) "Admin" "/admin" [kind]))))))
  (testing ":any-of — either look names the kind"
    (let [kind {:class :denied/either :signature {:any-of [{:region-visible "Forbidden"} {:region-visible "Login"}]}}]
      (is (= :denied/either (:answer (look (fake-browser "http://h/login" #{["Login" "submit"]}) "Admin" "/admin" [kind]))))
      (is (nil? (:answer (look (fake-browser "http://h/x" #{["Login" "submit"]}) "Admin" "/admin" [kind])))
          "Login's landmark at a foreign address is not Login recognized: the recognizer wants the address too")
      (is (= :denied/either (:answer (look (fake-browser "http://h/admin" #{["Forbidden" "notice"]}) "Admin" "/admin" [kind]))))
      (is (nil? (:answer (look (fake-browser "http://h/admin" #{}) "Admin" "/admin" [kind])))))))

(deftest under-a-base-path-every-address-is-the-door-as-navigated-to
  ;; sl-5tam / sl-4mmk: the matrix opens base + door (http://h/app/admin);
  ;; the look judges the same location, never the bare door
  (let [base "http://h/app"
        gone {:class :denied/gone :signature {:url-not :region}}
        out {:class :denied/out :signature {:url-not "/admin"}}
        at #(look (fake-browser %1 %2) %3 %4 %5 base)]
    (testing "allowed, with a landmark: Admin served at /app/admin is let in, never 'left the page'"
      (let [r (at "http://h/app/admin" #{["Admin" "user-table"]} "Admin" "/admin" [gone out redirect])]
        (is (= :let-in (:answer r)))
        (is (= :landmark (:grade r)))))
    (testing "allowed, address only: Reports at /app/reports"
      (let [r (at "http://h/app/reports" #{} "Reports" "/reports" [gone redirect])]
        (is (= :let-in (:answer r)))
        (is (= :address-only (:grade r)))))
    (testing "denied, with a landmark: redirected to /app/login with Login showing is the long form"
      (is (= :denied/redirect
             (:answer (at "http://h/app/login" #{["Login" "submit"]} "Admin" "/admin" [redirect forbidden])))))
    (testing "denied, address only: Reports left for /app/login is gone, and out of the /admin prefix"
      (is (= :denied/gone (:answer (at "http://h/app/login" #{} "Reports" "/reports" [gone]))))
      (is (= :denied/out (:answer (at "http://h/app/login" #{} "Admin" "/admin" [out])))))
    (testing "the bare door is not the page: /admin outside the mount is not Admin"
      (is (nil? (:answer (at "http://h/admin" #{["Admin" "user-table"]} "Admin" "/admin" [forbidden])))))
    (testing "a prefix keeps its slash: /admin/ does not cover /app/administrators"
      (is (= :denied/out2
             (:answer (at "http://h/app/administrators" #{} "Admin" "/admin"
                          [{:class :denied/out2 :signature {:url-not "/admin/"}}])))))
    (testing "a trailing slash on the base joins with exactly one"
      (is (= :let-in (:answer (look (fake-browser "http://h/app/admin" #{["Admin" "user-table"]})
                                    "Admin" "/admin" [gone out] "http://h/app/")))))))

(deftest a-control-signature-never-names-a-page-visit
  (is (= :let-in (:answer (look (fake-browser "http://h/admin" #{["Admin" "user-table"]}) "Admin" "/admin" [absent]))))
  (is (nil? (:answer (look (fake-browser "http://h/nowhere" #{}) "Admin" "/admin" [absent])))))

(deftest element-visible-reads-through-the-bindings
  (let [b (fake-browser "http://h/nav" #{["Nav" "admin-link"]})]
    (is (true? (observe/element-visible? b @intents "Nav.admin-link" :web)))
    (is (false? (observe/element-visible? b @intents "Login.submit" :web)))
    ;; sl-b2fz (deliberate change of a pinned behaviour): a reference the
    ;; resolver cannot read is a FAILED look, never "not visible"
    (let [e (try (observe/element-visible? b @intents "Login.no-such" :web) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (observe/observation-failed? e) "unresolvable is a failed read, not absent")
      (is (re-find #"unknown segment 'no-such'" (ex-message e))))))

(deftest web-classes-come-in-file-order
  (let [read (expectations/read-file "test/fixtures/denials-project/sl/expectations.edn")]
    (is (= [:denied/redirect :denied/forbidden :denied/absent]
           (mapv :class (observe/web-classes (:ok read)))))
    (is (= {:url-not :region :region-visible "Login"}
           (:signature (first (observe/web-classes (:ok read))))))))

;; -----------------------------------------------------------------------------
;; A look whose element went stale between the find and the read (sl-g42r)
;; -----------------------------------------------------------------------------

(defn- stale-then
  "A browser whose first `n` reads of `op` throw the stale-member error and
   whose later ones answer `answer`. `looks` counts the reads."
  [looks n answer]
  (let [throw-or (fn [v]
                   (if (<= (swap! looks inc) n)
                     (throw (browser-errors/stale-member :visible? {:el :h}))
                     v))]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (get-url [_] "http://h/nav")
      (visible? [_ _] (throw-or answer))
      (enabled? [_ _] true)
      (query-all [_ _scope _locator] []))))

(deftest a-stale-element-is-looked-at-again-not-read-as-absent
  (testing "stale once, then visible: the look answers from the page as it is"
    (let [looks (atom 0)]
      (is (true? (observe/element-visible? (stale-then looks 1 true) @intents "Nav.admin-link" :web)))
      (is (= 2 @looks))))
  (testing "the control read too: present, not nil"
    (is (= :present (observe/control-state (stale-then (atom 0) 1 true) @intents "Nav.admin-link" :web))))
  (testing "sl-b2fz (deliberate change of a pinned behaviour): stale every
            time — a bounded number of looks, then a FAILED read, never
            'not visible'"
    (let [looks (atom 0)
          e (try (observe/element-visible? (stale-then looks 1000 true) @intents "Nav.admin-link" :web) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (observe/observation-failed? e))
      (is (re-find #"went stale at each of 4 looks" (ex-message e)))
      (is (= 4 @looks) "the first look and three more")))
  (testing "the WebDriver answer is the same error to the observer"
    (let [looks (atom 0)
          b #_{:clj-kondo/ignore [:missing-protocol-method]}
          (reify bp/IBrowser
            (get-url [_] "http://h/nav")
            (visible? [_ _]
              (if (= 1 (swap! looks inc))
                (throw (ex-info "stale" {:type :etaoin/http-error
                                         :response {:value {:error "stale element reference"}}}))
                true))
            (query-all [_ _ _] []))]
      (is (true? (observe/element-visible? b @intents "Nav.admin-link" :web))))))

;; -----------------------------------------------------------------------------
;; sl-omb7: two classes that both match break the tie in FILE order
;; -----------------------------------------------------------------------------

(defn- classes-from [text]
  (let [f (doto (java.io.File/createTempFile "sl-omb7" ".edn") (.deleteOnExit))]
    (spit f text)
    (observe/web-classes (:ok (expectations/read-file (str f))))))

(deftest overlapping-classes-tie-break-in-declaration-order
  ;; a redirect from Admin to Login satisfies BOTH signatures
  (let [b (fake-browser "http://h/login" #{["Login" "submit"]})
        answer (fn [classes] (:answer (look b "Admin" "/admin" classes)))]
    (testing ":z declared before :a on ONE line — :z wins (file order, not the class name)"
      (let [cs (classes-from "{:denial-classes {:z {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}} :a {:desc \"d\" :signatures {:web {:url-not :region}}}}}")]
        (is (= [:z :a] (mapv :class cs)))
        (is (= :z (answer cs)))))
    (testing "the same two on separate lines — still :z"
      (let [cs (classes-from "{:denial-classes\n {:z {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}\n  :a {:desc \"d\" :signatures {:web {:url-not :region}}}}}")]
        (is (= :z (answer cs)))))
    (testing "declared the other way round — :a wins"
      (let [cs (classes-from "{:denial-classes {:a {:desc \"d\" :signatures {:web {:url-not :region}}} :z {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}}}")]
        (is (= [:a :z] (mapv :class cs)))
        (is (= :a (answer cs)))))
    (testing "the fallback (no index) keeps the map's own order, never the name"
      (let [m (array-map :z {:signatures {:web {:region-visible "Login"}}} :a {:signatures {:web {:url-not :region}}})]
        (is (= [:z :a] (mapv :class (observe/web-classes {:data {:denial-classes m} :indexed nil :content nil}))))))))

;; -----------------------------------------------------------------------------
;; sl-i5a2 — the page's own landmark and an in-page refusal, both showing
;; -----------------------------------------------------------------------------

(defn- counting-browser
  "`fake-browser`, counting its `visible?` reads by locator in `reads`, and
   throwing `(throws q)` for a locator in that map."
  [url visible reads throws]
  (let [inner (fake-browser url visible)]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (get-url [_] (bp/get-url inner))
      (visible? [_ locator]
        (swap! reads update (:q locator) (fnil inc 0))
        (when-let [e (get throws (:q locator))] (throw e))
        (bp/visible? inner locator))
      (query-all [_ s l] (bp/query-all inner s l)))))

(deftest the-page-s-landmark-and-an-in-page-refusal-together-are-neither-answer
  (let [table (binding-of "Admin" "user-table")
        notice (binding-of "Forbidden" "notice")]
    (testing "both showing at the door: the both-answer, at landmark grade"
      (let [r (look (fake-browser "http://h/admin" #{["Admin" "user-table"] ["Forbidden" "notice"]})
                    "Admin" "/admin" [forbidden])]
        (is (= {:landmark-and-refusal :denied/forbidden} (:answer r)))
        (is (= [:landmark true] ((juxt :grade :landmark-seen?) r)))))
    (testing "the refusal alone at the door: the refusal, as before"
      (is (= :denied/forbidden
             (:answer (look (fake-browser "http://h/admin" #{["Forbidden" "notice"]}) "Admin" "/admin" [forbidden])))))
    (testing "a refusal whose address left the door never reads the page's landmark"
      (let [reads (atom {})
            r (look (counting-browser "http://h/login" #{["Login" "submit"] ["Admin" "user-table"]} reads {})
                    "Admin" "/admin" [redirect])]
        (is (= :denied/redirect (:answer r)))
        (is (nil? (get @reads table)) "no landmark read: a redirect costs nothing more")))
    (testing "under a base path the door is the JOINED location (sl-5tam): both showing at base + door is the both-answer"
      (is (= {:landmark-and-refusal :denied/forbidden}
             (:answer (look (fake-browser "http://h/app/admin" #{["Admin" "user-table"] ["Forbidden" "notice"]})
                            "Admin" "/admin" [forbidden] "http://h/app")))))
    (testing "under a base path, the bare door is not the page's door: the landmark is never read, the refusal stands"
      (let [reads (atom {})
            r (look (counting-browser "http://h/admin" #{["Admin" "user-table"] ["Forbidden" "notice"]} reads {})
                    "Admin" "/admin" [forbidden] "http://h/app")]
        (is (= :denied/forbidden (:answer r)))
        (is (nil? (get @reads table)))))
    (testing "a page with no landmark has none to show: an in-place refusal stays a refusal"
      (is (= :denied/forbidden
             (:answer (look (fake-browser "http://h/reports" #{["Forbidden" "notice"]}) "Reports" "/reports" [forbidden])))))
    (testing "a failed landmark read is a failed look, never \"not showing\" (which would leave the refusal standing)"
      (let [reads (atom {})
            failure (browser-errors/driver-failure
                     (ex-info "throw+" {:type :etaoin/http-error :status 500
                                        :response {:value {:error "unknown error" :message "unknown error: boom"}}})
                     :visible? {:q table})
            b (counting-browser "http://h/admin" #{["Forbidden" "notice"]} reads {table failure})
            e (try (look b "Admin" "/admin" [forbidden]) nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (some? e))
        (is (observe/observation-failed? e))
        (is (= 1 (get @reads notice)))))))

;; -----------------------------------------------------------------------------
;; sl-59jn: a Playwright look that TIMED OUT is a failed look, never absence
;; -----------------------------------------------------------------------------
;;
;; The matrix has no step budget: the timeout it sees is Playwright's own
;; default on a page that did not answer (Fable, pass 3 B03: beside an open
;; alert, visible? on a present, shown button threw TimeoutError after 30 s).
;; The error is the adapter's composed one (`errors/playwright-timeout?`).

(defn- pw-timeout [op]
  (ex-info (str (name op) " {:css \"x\"} — TimeoutError: Timeout 30000ms exceeded.")
           {:type :playwright/error :class "com.microsoft.playwright.TimeoutError" :boundary true}))

(defn- timing-out
  "A browser at `url` on which `visible?` times out for the locators in `qs`
   — or, with `enabled-only?`, `visible?` answers true and `enabled?` times
   out. Every other locator is visible and enabled."
  ([url qs] (timing-out url qs false))
  ([url qs enabled-only?]
   #_{:clj-kondo/ignore [:missing-protocol-method]}
   (reify bp/IBrowser
     (get-url [_] url)
     (visible? [_ locator]
       (when (and (not enabled-only?) (contains? qs (:q locator))) (throw (pw-timeout :visible?)))
       true)
     (enabled? [_ locator]
       (when (contains? qs (:q locator)) (throw (pw-timeout :enabled?)))
       true)
     (query-all [_ _ _] []))))

(defn- failed-look [f]
  (try [:returned (f)]
       (catch clojure.lang.ExceptionInfo e
         (if (observe/observation-failed? e) [:failed (ex-message e)] [:threw (ex-message e)]))))

(deftest a-playwright-timeout-is-a-failed-look-never-absence
  (let [link (binding-of "Nav" "admin-link")]
    (testing "control: visible? timed out — a failed read, not nil (not rendered)"
      (let [[k msg] (failed-look #(observe/control-state (timing-out "http://h/nav" #{link}) @intents "Nav.admin-link" :web))]
        (is (= :failed k) (pr-str [k msg]))
        (is (re-find #"^Nav\.admin-link: the look failed — visible\? .*TimeoutError.*not read as absent" (str msg)))))
    (testing "control: visible, then enabled? timed out — a failed read, not nil"
      (let [[k msg] (failed-look #(observe/control-state (timing-out "http://h/nav" #{link} true) @intents "Nav.admin-link" :web))]
        (is (= :failed k) (pr-str [k msg]))
        (is (re-find #"enabled\? .*TimeoutError" (str msg)))))
    (testing "element-visible?: a failed read, not false"
      (is (= :failed (first (failed-look #(observe/element-visible? (timing-out "http://h/nav" #{link}) @intents "Nav.admin-link" :web)))))))
  (testing "a landmark look that timed out: a failed read, never 'not recognized'"
    (let [b (timing-out "http://h/admin" #{(binding-of "Admin" "user-table")})]
      (is (= :failed (first (failed-look #(observe/recognized b @intents "Admin" :web nil "http://h/admin")))))))
  (testing "control: the driver's own 'no such element' is still absence"
    (let [b #_{:clj-kondo/ignore [:missing-protocol-method]}
          (reify bp/IBrowser
            (get-url [_] "http://h/nav")
            (visible? [_ _] (throw (ex-info "no such element" {:type :browser/no-such-element
                                                               :response {:value {:error "no such element"}}})))
            (query-all [_ _ _] []))]
      (is (nil? (observe/control-state b @intents "Nav.admin-link" :web)))
      (is (false? (observe/element-visible? b @intents "Nav.admin-link" :web))))))

(deftest a-root-that-finds-two-is-the-ambiguous-refusal-never-a-failed-look
  ;; sl-xcrv: an intent :root, or a :cardinality :one collection, that
  ;; finds several is the two-matches answer (an unclassified "ambiguous"
  ;; row), not absence and not a failed read.
  (let [intents {:lookup {["Cart" "total"] {:bindings {:web {:css ".total"}}}}
                 :regions {"Cart" {:root {:web {:css ".cart"}} :collections {} :elements #{"total"}}
                           "Shop" {:collections {:cart {:intent "Cart" :cardinality :one}} :elements #{}}}}
        two-carts #_{:clj-kondo/ignore [:missing-protocol-method]}
        (reify bp/IBrowser
          (query-all [_ _ _] [{:el :mini} {:el :main}])
          (query-all-pruned [_ _ _ _] [{:el :mini} {:el :main}]))]
    (doseq [ref ["Cart.total" "Shop.cart.total"]]
      (testing ref
        (let [e (try (observe/element-visible? two-carts intents ref :web) nil
                     (catch clojure.lang.ExceptionInfo e e))]
          (is (some? e) "it threw")
          (is (observe/ambiguous-element? e) (some-> e ex-message))
          (is (= 2 (:count (ex-data e)))))))))
