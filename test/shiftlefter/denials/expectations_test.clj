(ns shiftlefter.denials.expectations-test
  "sl-lqhv: expectations.edn — located sibling-of-config, read with its line
   index, every ERROR lint firing with file + line, the vocabulary walk over
   keys only (Tower pin P2), the minimum valid file, the declared `:allowed`
   section's lints (sl-xl0c, S4: malformed entries, `:expect :allowed`
   outside it, a type both allowed and denied), set subjects, the R6
   session lints on the subjects glossary in their keyed shape (sl-snuc,
   S9/S10: the costume layer, the flat form, the costume's instance), and
   the S11 rule that a `:region-visible` region must be recognizable."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.edn]
            [clojure.spec.alpha :as s]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.expectations :as x]
            [shiftlefter.denials.expectations-spec :as xspec]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.stepengine.macros :as macros]
            [shiftlefter.svo.glossary :as glossary]))

(def ^:private root "test/fixtures/denials-project/sl/")

(def ^:private glossary
  (delay (:ok (glossary/load-all-glossaries-strict
               {:subjects (str root "glossary/subjects.edn")
                :intents (str root "glossary/intents")}))))

(def ^:private intents
  (delay (:ok (loader/load-all-intents (str root "glossary/intents")))))

(def ^:private registry
  (delay (:registry (macros/load-registries [(str root "macros/admin.ini")]))))

(defn- ctx []
  {:intents @intents
   :glossary @glossary
   :interfaces {:web {:type :web :adapter :etaoin}}
   :costumes {:member {:interface :web}}
   :macro-registry @registry
   :macros-enabled? true})

(defn- validate-text
  "Write `text` as a temp expectations.edn, read + validate it, return
   {:errors :warnings :path}."
  [text]
  (let [dir (fs/create-temp-dir {:prefix "sl-expectations"})
        path (str (fs/path dir x/file-name))]
    (spit path text)
    (let [read (x/read-file path)]
      (if (:error read)
        {:errors [(:error read)] :warnings [] :path path}
        (assoc (x/validate (:ok read) (ctx)) :path path)))))

(defn- types [issues] (mapv :type issues))

(defn- line-of [issues type]
  (some #(when (= type (:type %)) (get-in % [:def-site :line])) issues))

(defn- file-of [issues type]
  (some #(when (= type (:type %)) (get-in % [:def-site :file])) issues))

;; -----------------------------------------------------------------------------
;; Locate + read
;; -----------------------------------------------------------------------------

(deftest find-file-is-sibling-of-config
  (is (str/ends-with? (x/find-file (str root "shiftlefter.edn")) "/denials-project/sl/expectations.edn"))
  (is (str/ends-with? (x/find-file {:config-path (str root "shiftlefter.edn")}) "expectations.edn"))
  (is (nil? (x/find-file nil)) "no config, no project root, no file")
  (is (nil? (x/find-file "test/fixtures/plan-project/sl/shiftlefter.edn")) "a project without one"))

(deftest fixture-reads-with-its-line-index
  (let [{:keys [ok]} (x/read-file (str root "expectations.edn"))]
    (is (map? (:data ok)))
    (is (some? (:indexed ok)) "the index pass vouched for itself")
    (is (= 1 (:expectations/version (:data ok))))))

(deftest fixture-validates-clean
  (let [{:keys [ok]} (x/read-file (str root "expectations.edn"))]
    (is (= {:errors [] :warnings []} (x/validate ok (ctx))))))

(deftest minimum-valid-file
  (testing "version + :default + :denial-classes, zero cells"
    (is (= [] (:errors (validate-text
                        "{:expectations/version 1
                          :default {:expect :denied/redirect}
                          :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}}}"))))))

;; -----------------------------------------------------------------------------
;; ERROR lints, each with file + line
;; -----------------------------------------------------------------------------

(def ^:private classes
  ":denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:url-not :region :region-visible \"Login\"}}}
                    :denied/absent {:desc \"a\" :signatures {:web {:element-absent true}}}}")

(deftest unreadable-file-names-the-line
  (let [{:keys [errors path]} (validate-text "{:expectations/version 1\n :default {:expect :x}\n :default {:expect :y}}")]
    (is (= [:expectations/unreadable] (types errors)))
    (is (= path (file-of errors :expectations/unreadable)))
    (is (re-find #"Duplicate key" (:message (first errors))))))

(deftest missing-default
  (let [{:keys [errors path]} (validate-text (str "{:expectations/version 1\n " classes "}"))]
    (is (some #{:expectations/missing-default} (types errors)))
    (is (= path (file-of errors :expectations/missing-default)))
    (is (= 1 (line-of errors :expectations/missing-default)))))

(deftest default-must-be-a-denial
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :allowed}\n " classes "}"))]
    (is (some #{:expectations/default-not-a-denial} (types errors)))
    (is (= 2 (line-of errors :expectations/default-not-a-denial)))))

(deftest bad-version
  (let [{:keys [errors]} (validate-text (str "{:default {:expect :denied/redirect}\n " classes "}"))]
    (is (some #{:expectations/bad-version} (types errors))))
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 7 :default {:expect :denied/redirect}\n " classes "}"))]
    (is (some #{:expectations/bad-version} (types errors)))))

(deftest unknown-region-element-subject-class-in-a-row
  (let [{:keys [errors path]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :cells [{:region \"Nope\" :subject :guest :expect :denied/redirect}\n"
                            "         {:element \"Nav.missing\" :subject :guest :expect :denied/absent}\n"
                            "         {:region \"Admin\" :subject :nobody :expect :denied/redirect}\n"
                            "         {:region \"Admin\" :subject :guest :expect :denied/hidden}\n"
                            "         {:region \"Admin\" :subject :member :expect #{:denied/redirect :denied/nope}}]}"))]
    (is (= path (file-of errors :expectations/unknown-region)))
    (is (= 5 (line-of errors :expectations/unknown-region)))
    (is (= 6 (line-of errors :expectations/unknown-element)))
    (is (= 7 (line-of errors :expectations/unknown-subject)))
    (is (= 8 (line-of errors :expectations/unknown-class)))
    (is (= [:expectations/unknown-class :expectations/unknown-class]
           (filterv #{:expectations/unknown-class} (types errors)))
        "a set of classes is checked member by member")))

(deftest duplicate-cell-names-the-second-row
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :cells [{:region \"Admin\" :subject :guest :expect :denied/redirect}\n"
                            "         {:region \"Admin\" :subject :guest :expect :denied/redirect}]}"))]
    (is (= [:expectations/duplicate-cell] (types errors)))
    (is (= 6 (line-of errors :expectations/duplicate-cell)))
    (is (re-find #"line 5" (:message (first errors)))))
  (testing "an :interface-pinned row and an unpinned one for the same place collide too"
    (let [{:keys [errors]}
          (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                              " :cells [{:region \"Admin\" :subject :guest :expect :denied/redirect}\n"
                              "         {:region \"Admin\" :subject :guest :interface :web :expect :denied/redirect}]}"))]
      (is (= [:expectations/duplicate-cell] (types errors))))))

(deftest a-set-subject-row-collides-member-by-member
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :cells [{:region \"Admin\" :subject #{:guest :member} :expect :denied/redirect}\n"
                            "         {:region \"Admin\" :subject :guest :expect :denied/redirect}]}"))]
    (is (= [:expectations/duplicate-cell] (types errors)))
    (is (= 6 (line-of errors :expectations/duplicate-cell))))
  (testing "an empty set names nobody"
    (let [{:keys [errors]}
          (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                              " :cells [{:region \"Admin\" :subject #{} :expect :denied/redirect}]}"))]
      (is (= [:expectations/bad-row] (types errors))))))

;; -----------------------------------------------------------------------------
;; The :allowed section (sl-xl0c, S4)
;; -----------------------------------------------------------------------------

(deftest allowed-section-lints-name-the-entry
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :allowed {\"Nope\" :any\n"
                            "           \"Admin\" #{:nobody}\n"
                            "           \"Login\" [:guest]\n"
                            "           \"Dashboard\" #{}\n"
                            "           \"Reports\" :any}}"))]
    (is (= [:expectations/unknown-region :expectations/unknown-subject :expectations/bad-row]
           (types errors)))
    (is (= 6 (line-of errors :expectations/unknown-subject)) "the entry's own line when its value is a set")
    (is (= 5 (line-of errors :expectations/unknown-region)) "a scalar value: the section's line")
    (is (= 7 (line-of errors :expectations/bad-row)) "a vector value: its own line"))
  (testing "not a map"
    (let [{:keys [errors]}
          (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                              " :allowed [\"Admin\"]}"))]
      (is (= [:expectations/bad-row] (types errors)))
      (is (= 5 (line-of errors :expectations/bad-row)))))
  (testing "absent :allowed is legal (every door is then unmeasured — the planner's business)"
    (is (= [] (:errors (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "}")))))))

(deftest expect-allowed-anywhere-but-the-section-points-at-it
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :cells [{:region \"Admin\" :subject :guest :expect :allowed}]}"))]
    (is (= [:expectations/allowed-is-declared] (types errors)))
    (is (= 5 (line-of errors :expectations/allowed-is-declared)))
    (is (re-find #"put \"Admin\" #\{:guest\} there" (:message (first errors)))))
  (testing "a per-subject default of :allowed is the same error"
    (let [{:keys [errors]}
          (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n"
                              " :defaults {:member {:expect :allowed}}\n " classes "}"))]
      (is (= [:expectations/allowed-is-declared] (types errors)))
      (is (= 3 (line-of errors :expectations/allowed-is-declared))))))

(deftest a-type-both-allowed-and-denied-names-both-lines
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :allowed {\"Admin\" #{:admin :member}\n"
                            "           \"Login\" :any}\n"
                            " :cells [{:region \"Admin\" :subject #{:guest :member} :expect :denied/redirect}\n"
                            "         {:region \"Login\" :subject :guest :expect :denied/redirect}]}"))]
    (is (= [:expectations/allowed-and-denied :expectations/allowed-and-denied] (types errors)))
    (let [[admin login] errors]
      (is (= {:region "Admin" :subject :member :allowed-line 5} (select-keys admin [:region :subject :allowed-line])))
      (is (= 7 (get-in admin [:def-site :line])) "the row's line is the site")
      (is (re-find #"lists :member for that page \(line 5\)" (:message admin)))
      (is (= {:region "Login" :subject :guest :allowed-line 6} (select-keys login [:region :subject :allowed-line]))
          "sl-lmdi (d): a scalar :any carries its own line, not the section's")
      (is (re-find #"says :any" (:message login)))
      (is (= 8 (get-in login [:def-site :line]))))))

;; -----------------------------------------------------------------------------
;; Controls as keys in :allowed (S18, sl-ilq3)
;; -----------------------------------------------------------------------------

(deftest a-control-in-allowed-needs-the-element-default
  (testing "a dotted key is a control; with :default :element the file is clean"
    (is (= [] (:errors (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " classes "\n"
                                           " :allowed {\"Admin\" #{:admin}\n"
                                           "           \"Nav.admin-link\" #{:admin}}}"))))))
  (testing "without it: an error naming the control and the fix"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                                               " :allowed {\"Nav.admin-link\" #{:admin}}}"))]
      (is (= [:expectations/missing-element-default] (types errors)))
      (is (= 2 (line-of errors :expectations/missing-element-default)) "the :default line")
      (is (re-find #"names a control \(Nav.admin-link\) but :default has no :element" (:message (first errors))))
      (is (re-find #"\{:default \{:expect :denied/redirect :element :denied/absent\}\}" (:message (first errors))))))
  (testing "no controls, no :element needed (every existing file stays clean)"
    (is (= [] (:errors (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                                           " :allowed {\"Admin\" #{:admin}}}")))))))

(deftest the-element-default-must-be-an-element-class
  (let [file (fn [element] (str "{:expectations/version 1\n :default {:expect :denied/redirect :element " element "}\n " classes "\n"
                                " :allowed {\"Nav.admin-link\" #{:admin}}}"))]
    (testing "a page class (its signature reads the address and a region)"
      (let [{:keys [errors]} (validate-text (file ":denied/redirect"))]
        (is (= [:expectations/not-an-element-class] (types errors)))
        (is (= 2 (line-of errors :expectations/not-an-element-class)))
        (is (re-find #":default :element names :denied/redirect, whose :web signature reads a PAGE" (:message (first errors))))))
    (testing "an undeclared class"
      (is (= [:expectations/unknown-class] (types (:errors (validate-text (file ":denied/nope")))))))
    (testing ":allowed is declared on the line, not here"
      (is (= [:expectations/allowed-is-declared] (types (:errors (validate-text (file ":allowed")))))))
    (testing "a set of element classes is a tolerance like any other"
      (is (= [] (:errors (validate-text (file "#{:denied/absent}"))))))))

(deftest a-cells-element-row-must-name-an-element-class-too
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                                             " :cells [{:element \"Nav.admin-link\" :subject :guest :expect :denied/redirect}]}"))]
    (is (= [:expectations/not-an-element-class] (types errors)))
    (is (= 5 (line-of errors :expectations/not-an-element-class)) "the row's line")
    (is (re-find #"cell row for \"Nav.admin-link\" names :denied/redirect" (:message (first errors))))))

(deftest an-unknown-control-in-allowed-is-the-element-error
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " classes "\n"
                                             " :allowed {\"Nav.missing\" #{:admin}\n"
                                             "           \"Nav.admin-link\" [:admin]}}"))]
    (is (= [:expectations/unknown-element :expectations/bad-row] (types errors)))
    (is (= 5 (line-of errors :expectations/unknown-element)))
    (is (re-find #":allowed names control \"Nav.missing\"" (:message (first errors))))
    (is (= 6 (line-of errors :expectations/bad-row)) "a control's value is linted like a page's")))

(deftest a-type-both-shown-and-refused-a-control-names-both-lines
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " classes "\n"
                                             " :allowed {\"Nav.admin-link\" #{:admin :member}}\n"
                                             " :cells [{:element \"Nav.admin-link\" :subject :member :expect :denied/absent}]}"))]
    (is (= [:expectations/allowed-and-denied] (types errors)))
    (let [[e] errors]
      (is (= {:element "Nav.admin-link" :subject :member :allowed-line 5} (select-keys e [:element :subject :allowed-line])))
      (is (= 6 (get-in e [:def-site :line])))
      (is (re-find #"refuses :member the control Nav.admin-link but :allowed lists :member as shown it \(line 5\)" (:message e))))))

(deftest malformed-rows
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :cells [{:region \"Admin\" :element \"Nav.admin-link\" :subject :guest :expect :denied/redirect}\n"
                            "         {:region \"Admin\" :subject :guest :expect :denied/redirect :object 7}\n"
                            "         {:region \"Admin\" :subject :guest :expect \"redirect\"}\n"
                            "         {:region \"Admin\" :subject :guest :interface :sms :expect :denied/redirect}]}"))]
    (is (= 3 (count (filter #{:expectations/bad-row} (types errors)))))
    (is (= 8 (line-of errors :expectations/unknown-interface)))))

(deftest unparseable-signatures
  (let [{:keys [errors]}
        (validate-text "{:expectations/version 1
                         :default {:expect :denied/redirect}
                         :denial-classes
                         {:denied/redirect {:desc \"d\" :signatures {:web {:status 302}}}
                          :denied/nope {:desc \"d\" :signatures {:web {:region-visible \"Nope\"}}}
                          :denied/url {:desc \"d\" :signatures {:web {:url-not \"admin\"}}}
                          :denied/abs {:desc \"d\" :signatures {:web {:element-absent false}}}
                          :denied/api {:desc \"accepted as data\" :signatures {:api {:status 403}}}
                          :denied/any {:desc \"d\" :signatures {:web {:any-of []}}}}}")]
    (is (= 5 (count (filter #{:expectations/unparseable-signature} (types errors)))))
    (is (= 4 (line-of errors :expectations/unparseable-signature)))
    (is (not-any? #(= :denied/api (:class %)) errors) ":api signatures are data, not read")))

(deftest signature-tie
  (let [{:keys [errors]}
        (validate-text "{:expectations/version 1
                         :default {:expect :denied/a}
                         :denial-classes
                         {:denied/a {:desc \"a\" :signatures {:web {:region-visible \"Login\"}}}
                          :denied/b {:desc \"b\" :signatures {:web {:any-of [{:region-visible \"Login\"}]}}}}}")]
    (is (= [:expectations/signature-tie] (types errors)))
    (is (= [:denied/a :denied/b] (:classes (first errors))))
    (is (= 5 (line-of errors :expectations/signature-tie)) "the later of the two is the site")))

(deftest forbidden-vocabulary-walks-keys-at-any-depth-never-values
  (let [{:keys [errors]}
        (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                            " :cells [{:region \"Admin\" :subject :guest :expect :denied/redirect\n"
                            "          :notes {:why {:policy \"we permit nothing\"}}}]}"))]
    ;; sl-jigp (a deliberate change of this pin): the row's :notes is now
    ;; an unknown key of its own; the vocabulary lint still names :policy
    ;; once and never the string value
    (is (= [:expectations/forbidden-vocabulary :expectations/unknown-key] (types errors))
        "the string value 'permit' is never inspected (P2)")
    (is (= [:cells 0 :notes] (:path (second errors))))
    (is (= :policy (:key (first errors))))
    (is (= 6 (line-of errors :expectations/forbidden-vocabulary)) "the line of the map the key sits in"))
  (testing "inside a vector of maps, at the top level, as a class key"
    (doseq [[text k] [["{:expectations/version 1 :allow true :default {:expect :denied/redirect} :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:element-absent true}}}}}" :allow]
                      ["{:expectations/version 1 :default {:expect :denied/redirect} :denial-classes {:denied/redirect {:desc \"d\" :grant 1 :signatures {:web {:element-absent true}}}}}" :grant]]]
      (is (some #(and (= :expectations/forbidden-vocabulary (:type %)) (= k (:key %)))
                (:errors (validate-text text)))))))

(deftest format-issue-carries-file-and-line
  (is (= "expectations error: boom (sl/expectations.edn:12)"
         (x/format-issue {:message "boom" :def-site {:file "sl/expectations.edn" :line 12}} :error)))
  (is (= "expectations warning: boom (sl/expectations.edn)"
         (x/format-issue {:message "boom" :def-site {:file "sl/expectations.edn"}} :warning))))

;; -----------------------------------------------------------------------------
;; R6 — subject sessions
;; -----------------------------------------------------------------------------

(defn- session-issues [subjects ctx-overrides]
  (x/session-issues {:subjects subjects
                     :def-sites {:subjects (into {} (map (fn [k] [k {:file "subjects.edn" :line 3}])) (keys subjects))}}
                    (merge {:interfaces {:web {:type :web}} :costumes {:a {:interface :web}}
                            :macro-registry {"admin logs in" {}} :macros-enabled? true}
                           ctx-overrides)))

(defn- one-message [subjects & [ctx-overrides]]
  (let [issues (session-issues subjects ctx-overrides)]
    (is (= 1 (count issues)) (pr-str issues))
    (:message (first issues))))

(deftest fixture-sessions-are-clean
  (is (= [] (x/session-issues @glossary (ctx)))))

(deftest session-shapes-keyed-by-interface
  (testing "the legal shapes raise nothing (S9/S10)"
    (is (= [] (session-issues {:a {:session {:web {:auth :none}}}
                               :b {:wears :b :desc ":wears alone — unprovisionable, counted, not an error"}
                               :c {:session {:web {:auth {:macro "admin logs in"}}}}
                               :d {:session {:web {:auth {:fn 'acme.auth/login}}}}
                               :e {:wears :a :session {:web {:auth :costume}}}
                               :f {:wears :a :session {:web {:auth {:macro "admin logs in"}}}}
                               :g {:desc "silence is unprovisionable, not an error"}}
                              {})))
    (is (= [] (session-issues {:a {:session {:web-tor {:auth :none}}}}
                              {:interfaces {:web {:type :web} :web-tor {:type :web}}}))
        "an instance name is a key")
    (is (= [] (session-issues {:a {:session {:web {:auth :none}}}}
                              {:interfaces {:web {:type :web} :web-tor {:type :web}}}))
        "a type with a type-named instance resolves to it")
    (is (= [] (session-issues {:a {:session {:web {:auth :none}}}}
                              {:interfaces {:main {:type :web}}}))
        "a type with one instance resolves to it, whatever its name"))
  (testing "the flat pre-S10 form is one error with the def-site"
    (let [[i] (session-issues {:a {:session {:auth :none}}} {})]
      (is (= :expectations/subject-session (:type i)))
      (is (= {:file "subjects.edn" :line 3} (:def-site i)))
      (is (re-find #"keyed by interface" (:message i)))
      (is (re-find #":session \{:web \{:auth" (:message i))))
    (is (re-find #":instance is gone" (one-message {:a {:session {:auth :none :instance :web}}})))
    (is (re-find #"keyed by interface" (one-message {:a {:session :none}}))))
  (testing "a key must name a configured instance or type"
    (is (re-find #"key :tor names no configured interface instance or type" (one-message {:a {:session {:tor {:auth :none}}}})))
    (is (re-find #"configured instances \[:web\], types \[:web\]" (one-message {:a {:session {:tor {:auth :none}}}})))
    (is (re-find #"is an interface type with 2 configured instances \[:web-a :web-b\] and none is named :web — name the instance"
                 (one-message {:a {:session {:web {:auth :none}}}}
                              {:interfaces {:web-a {:type :web} :web-b {:type :web}}}))))
  (testing "sl-lmdi (a): two keys that resolve to one instance are one error, in either order"
    (let [ifaces {:interfaces {:storefront {:type :web}}}]
      (doseq [session [(array-map :web {:auth :none} :storefront {:auth {:macro "admin logs in"}})
                       (array-map :storefront {:auth {:macro "admin logs in"}} :web {:auth :none})]]
        (let [[i :as issues] (session-issues {:a {:session session}} ifaces)]
          (is (= 1 (count issues)) (pr-str issues))
          (is (= :expectations/subject-session (:type i)))
          (is (= {:file "subjects.edn" :line 3} (:def-site i)))
          (is (re-find #"subject :a :session keys :storefront and :web both name instance :storefront — one session per instance; drop one"
                       (:message i))))))
    (is (= [] (session-issues {:a {:session {:web-a {:auth :none} :web-b {:auth :none}}}}
                              {:interfaces {:web-a {:type :web} :web-b {:type :web}}}))
        "two instances, two sessions: no clash"))
  (testing "the per-interface value is {:auth …}"
    (is (re-find #":web must be a map \{:auth …\}" (one-message {:a {:session {:web :none}}})))
    (is (re-find #":web declares no :auth" (one-message {:a {:session {:web {}}}})))
    (is (re-find #":web has unknown key\(s\) \[:instance\]" (one-message {:a {:session {:web {:auth :none :instance :web}}}})))
    (is (re-find #":web has unknown key\(s\) \[:wears\]" (one-message {:a {:session {:web {:auth :none :wears :a}}}}))))
  (testing "auth shapes"
    (is (re-find #"not in the loaded registry" (one-message {:a {:session {:web {:auth {:macro "nope"}}}}})))
    (is (re-find #"needs macros enabled" (one-message {:a {:session {:web {:auth {:macro "admin logs in"}}}}} {:macros-enabled? false})))
    (is (re-find #"qualified symbol" (one-message {:a {:session {:web {:auth {:fn 'login}}}}})))
    (is (re-find #":auth is :none, \{:macro \"name\"\}, \{:fn my.ns/login\} or :costume" (one-message {:a {:session {:web {:auth :anonymous}}}}))))
  (testing ":auth :costume needs the type's :wears (S9, pin 3)"
    (let [msg (one-message {:a {:session {:web {:auth :costume}}}})]
      (is (re-find #"the type wears nothing — add :wears" msg))
      (is (not (re-find #"persona" msg))))
    (is (re-find #"the matrix reads the type's :wears only; a persona's :wears does not count"
                 (one-message {:a {:instances [{:id :p :wears :p}] :session {:web {:auth :costume}}}})))
    (is (re-find #"the matrix reads the type's :wears only"
                 (one-message {:a {:instances [:p] :instance-meta {:p {:wears :p}} :session {:web {:auth :costume}}}}))
        "the normalized persona shape too"))
  (testing "a declared costume's :interface must be the session's instance (Q3)"
    (is (re-find #":web-tor :auth :costume wears :a, declared for instance :web in :costumes — the :web-tor session cannot be logged in by it"
                 (one-message {:a {:wears :a :session {:web-tor {:auth :costume}}}}
                              {:interfaces {:web {:type :web} :web-tor {:type :web}}})))
    (is (= [] (session-issues {:a {:wears :a :session {:web {:auth {:macro "admin logs in"}} :web-tor {:auth {:macro "admin logs in"}}}}}
                              {:interfaces {:web {:type :web} :web-tor {:type :web}}}))
        "a recipe elsewhere is fine: the layer simply does not apply there")
    (is (= [] (session-issues {:a {:wears :a :session {:web-tor {:auth :costume}}}}
                              {:interfaces {:web {:type :web} :web-tor {:type :web}} :costumes {}}))
        "an undeclared costume cannot be checked here (the planner warns)")))

;; -----------------------------------------------------------------------------
;; S11 — a signature's region must be recognizable
;; -----------------------------------------------------------------------------

;; -----------------------------------------------------------------------------
;; Slice two (sl-tf6n): the disabled control (S16) and :not-checked (S20)
;; -----------------------------------------------------------------------------

(def ^:private disabled-classes
  ":denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:url-not :region :region-visible \"Login\"}}}
                  :denied/absent {:desc \"d\" :signatures {:web {:element-absent true}}}
                  :denied/disabled {:desc \"d\" :signatures {:web {:element-disabled true}}}}")

(deftest element-disabled-is-an-element-condition
  (testing "a class with it is an element class: usable as the element default and on a control row, alone or in a set"
    (is (= [] (:errors (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/disabled}\n " disabled-classes "\n"
                                           " :allowed {\"Nav.admin-link\" #{:admin}}\n"
                                           " :cells [{:element \"Nav.admin-link\" :subject :guest :expect #{:denied/absent :denied/disabled}}]}")))))
    (is (x/element-class? {:denied/disabled {:signatures {:web {:element-disabled true}}}} :denied/disabled)))
  (testing "it takes true"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/x}\n"
                                               " :denial-classes {:denied/x {:desc \"d\" :signatures {:web {:element-disabled false}}}}}"))]
      (is (= [:expectations/unparseable-signature] (types errors)))
      (is (re-find #":element-disabled takes true" (:message (first errors))))))
  (testing "absent and disabled in ONE map can never both hold: an error pointing at the two ways to say either"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/x}\n"
                                               " :denial-classes {:denied/x {:desc \"d\" :signatures {:web {:element-absent true :element-disabled true}}}}}"))]
      (is (= [:expectations/unparseable-signature] (types errors)))
      (is (re-find #"can never both hold — declare two classes \(or two :any-of alternatives\)" (:message (first errors))))))
  (testing "the unknown-key message names it"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/x}\n"
                                               " :denial-classes {:denied/x {:desc \"d\" :signatures {:web {:element-greyed true}}}}}"))]
      (is (re-find #"know :region-visible, :url-not, :element-absent and :element-disabled" (:message (first errors)))))))

(deftest not-checked-names-pages-with-a-reason-in-source
  (let [file (fn [nc] (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                           " :allowed {\"Admin\" #{:admin}}\n"
                           " :not-checked " nc "}"))]
    (testing "a known page with a reason is clean"
      (is (= [] (:errors (validate-text (file "{\"Reports\" \"needs a cart; no cold door\"}"))))))
    (testing "an unknown page"
      (let [{:keys [errors]} (validate-text (file "{\"Checkout\" \"needs a cart\"}"))]
        (is (= [:expectations/unknown-region] (types errors)))
        (is (= 6 (line-of errors :expectations/unknown-region)) "the entry's line")
        (is (re-find #":not-checked names unknown page \"Checkout\"" (:message (first errors))))))
    (testing "the reason is required and non-blank"
      (is (= [:expectations/bad-row] (types (:errors (validate-text (file "{\"Reports\" \"\"}"))))))
      (is (= [:expectations/bad-row] (types (:errors (validate-text (file "{\"Reports\" nil}"))))))
      (is (re-find #"needs a reason — a non-blank string" (:message (first (:errors (validate-text (file "{\"Reports\" 3}"))))))))
    (testing "a page under :allowed and :not-checked is one or the other"
      (let [{:keys [errors]} (validate-text (file "{\"Admin\" \"not today\"}"))]
        (is (= [:expectations/not-checked-and-allowed] (types errors)))
        (is (re-find #"\"Admin\" is under :allowed \(line 5\) and under :not-checked" (:message (first errors))))))
    (testing "not a map"
      (is (= [:expectations/bad-row] (types (:errors (validate-text (file "[\"Reports\"]")))))))))

(deftest a-scalar-entry-is-named-at-its-own-line
  ;; sl-lmdi (d): `"X" :any` and every :not-checked reason are scalars; the
  ;; line named is the entry's, not its section's first line
  (let [text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n"
                  " :allowed {\"Admin\" #{:admin}\n"
                  "           \"Dashboard\" :any}\n"
                  " :not-checked {\"Login\" \"the door\"\n"
                  "               \"Checkout\" \"needs a cart\"}\n"
                  " :cells [{:region \"Dashboard\" :subject :guest :expect :denied/redirect}]}")
        {:keys [errors]} (validate-text text)
        denied (first (filter #(= :expectations/allowed-and-denied (:type %)) errors))
        unknown (first (filter #(= :expectations/unknown-region (:type %)) errors))]
    (is (re-find #":allowed says :any for that page \(line 6\)" (:message denied)) (:message denied))
    (is (= 6 (:allowed-line denied)) "the entry's own line, not the section's 5")
    (is (= 8 (get-in unknown [:def-site :line])) "the :not-checked entry's own line, not the section's 7")))

(deftest a-control-on-a-page-declared-not-checked-is-refused
  ;; sl-lmdi (c): a control is looked for on its own page; a page declared
  ;; not checked is never visited, so its controls could only end `not
  ;; reached`
  (let [text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " classes "\n"
                  " :allowed {\"Admin\" #{:admin}\n"
                  "           \"Reports.table\" #{:admin}}\n"
                  " :not-checked {\"Reports\" \"needs a report; no cold door\"}}")
        {:keys [errors]} (validate-text text)
        e (first (filter #(= :expectations/control-on-not-checked-page (:type %)) errors))]
    (is (= [:expectations/control-on-not-checked-page] (types errors)) (pr-str errors))
    (is (= 6 (get-in e [:def-site :line])) "the control's own line")
    (is (= "control Reports.table is listed under :allowed, but Reports is under :not-checked (line 7) — a control is looked for on its own page, which is never visited; drop the control line or check the page"
           (:message e))))
  (testing "a hand-written control row on that page is the same mistake"
    (let [text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " classes "\n"
                    " :allowed {\"Admin\" #{:admin}}\n"
                    " :not-checked {\"Reports\" \"needs a report; no cold door\"}\n"
                    " :cells [{:element \"Reports.table\" :subject :guest :expect :denied/absent}]}")
          {:keys [errors]} (validate-text text)]
      (is (= [:expectations/inert-row] (types errors)) (pr-str errors))
      (is (re-find #"cell row refuses the control Reports.table, but Reports is declared not checked \(:not-checked, line 6\)"
                   (:message (first errors)))))))

(deftest a-region-visible-signature-needs-an-address-or-a-landmark
  (let [text "{:expectations/version 1\n :default {:expect :denied/nav}\n :denial-classes\n {:denied/nav {:desc \"the nav shows\"\n               :signatures {:web {:region-visible \"Nav\"}}}}\n :allowed {}\n :cells []}"
        {:keys [errors]} (validate-text text)]
    (is (= [:expectations/signature-unrecognizable] (types errors)))
    (is (= 4 (line-of errors :expectations/signature-unrecognizable)) "the class's line")
    (is (re-find #"\"Nav\" names a region with no :location on a web instance and no :landmark" (:message (first errors))))
    (is (re-find #"give the intent a :landmark" (:message (first errors)))))
  (testing "Forbidden has no door but a landmark; Login has a door — both recognizable"
    (is (= [] (:errors (validate-text "{:expectations/version 1\n :default {:expect :denied/f}\n :denial-classes\n {:denied/f {:desc \"f\" :signatures {:web {:any-of [{:region-visible \"Forbidden\"} {:region-visible \"Login\"}]}}}}\n :allowed {}\n :cells []}"))))))

;; -----------------------------------------------------------------------------
;; sl-cyg0: the matrix's own answer words are not class names
;; -----------------------------------------------------------------------------

(defn- with-class [cls web]
  ;; sl-s6lj: an element class goes in the element slot (a page class beside
  ;; it for the page default), a page class in the page slot
  (if (re-find #":element-" web)
    (str "{:expectations/version 1
           :default {:expect :denied/page :element " cls "}
           :denial-classes {" cls " {:desc \"d\" :signatures {:web " web "}}
                            :denied/page {:desc \"p\" :signatures {:web {:region-visible \"Login\"}}}}}")
    (str "{:expectations/version 1
           :default {:expect " cls "}
           :denial-classes {" cls " {:desc \"d\" :signatures {:web " web "}}}}")))

(deftest the-matrix-answer-words-are-reserved-class-names
  (doseq [[cls web] [[":let-in" "{:region-visible \"Login\"}"]
                     [":present" "{:element-absent true}"]
                     [":absent" "{:element-absent true}"]
                     [":disabled" "{:element-disabled true}"]
                     [":allowed" "{:region-visible \"Login\"}"]]]
    (testing cls
      (let [{:keys [errors]} (validate-text (with-class cls web))
            e (first (filter #(= :expectations/unparseable-signature (:type %)) errors))]
        (is (some? e) (pr-str errors))
        (is (= (keyword (subs cls 1)) (:class e)))
        (is (= 3 (get-in e [:def-site :line])) "the class's own line")
        (is (str/includes? (:message e) (str cls " is ")) (:message e)))))
  (testing "condition 3: only the BARE names — a namespaced spelling is an ordinary class"
    (doseq [[cls web] [[":denied/absent" "{:element-absent true}"]
                       [":denied/present" "{:element-absent true}"]
                       [":denied/let-in" "{:region-visible \"Login\"}"]
                       [":denied/disabled" "{:element-disabled true}"]]]
      (is (= [] (:errors (validate-text (with-class cls web)))) cls))))

;; -----------------------------------------------------------------------------
;; sl-tgi8: :any-of stands alone
;; -----------------------------------------------------------------------------

(deftest any-of-stands-alone-in-its-map
  (testing "a recognized sibling and an unknown (typo) sibling are both refused, naming them"
    (let [{:keys [errors]}
          (validate-text "{:expectations/version 1
                           :default {:expect :denied/redirect}
                           :denial-classes
                           {:denied/redirect {:desc \"d\" :signatures {:web {:any-of [{:url-not :region}] :region-visible \"Login\"}}}
                            :denied/typo {:desc \"d\" :signatures {:web {:any-of [{:url-not :region}] :regoin-visible \"Login\"}}}}}")
          bad (filter #(= :expectations/unparseable-signature (:type %)) errors)]
      (is (= [:denied/redirect :denied/typo] (mapv :class bad)) (pr-str errors))
      (is (str/includes? (:message (first bad)) ":region-visible"))
      (is (str/includes? (:message (second bad)) ":regoin-visible"))
      (is (str/includes? (:message (first bad)) "inside each alternative"))))
  (testing "alone it is still fine"
    (is (= [] (:errors (validate-text "{:expectations/version 1
                                       :default {:expect :denied/redirect}
                                       :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:any-of [{:url-not :region :region-visible \"Login\"}]}}}}}"))))))

;; -----------------------------------------------------------------------------
;; sl-749r: the file is ONE form
;; -----------------------------------------------------------------------------

(def ^:private one-map
  "{:expectations/version 1
 :default {:expect :denied/redirect}
 :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}}}")

(deftest a-second-form-is-an-error-at-its-line
  (testing "a trailing map"
    (let [{:keys [errors]} (validate-text (str one-map "\n\n{:allowed {\"Admin\" :any}}\n"))]
      (is (= [:expectations/unreadable] (types errors)))
      (is (= 5 (line-of errors :expectations/unreadable)) "the map is lines 1-3; the second form is on 5")
      (is (str/includes? (:message (first errors)) "more than one form"))))
  (testing "a trailing bare value"
    (let [{:keys [errors]} (validate-text (str one-map "\n:oops\n"))]
      (is (= [:expectations/unreadable] (types errors)))
      (is (= 4 (line-of errors :expectations/unreadable)))))
  (testing "a dangling opening brace is a read error"
    (let [{:keys [errors]} (validate-text (str one-map "\n{\n"))]
      (is (= [:expectations/unreadable] (types errors)))))
  (testing "condition 4: trailing whitespace, comments and a #_ discard stay legal"
    (is (= [] (:errors (validate-text (str one-map "\n\n   \n;; a closing note\n#_{:draft true}\n;; end\n")))))
    (is (= [] (:errors (validate-text (str one-map "   ")))))))

;; -----------------------------------------------------------------------------
;; sl-rgye: a control is ONE element — [*] is refused at planning
;; -----------------------------------------------------------------------------

(deftest a-wildcard-control-is-refused-with-the-segment-named
  (doseq [[label ref seg] [["terminal element" "Admin.user-table[*]" "user-table"]
                           ["parent collection" "Admin.rows[*].edit" "rows"]]]
    (testing (str label " in :allowed")
      (let [{:keys [errors]} (validate-text (str "{:expectations/version 1
                                                  :default {:expect :denied/redirect :element :denied/absent}
                                                  " classes "
                                                  :allowed {\"Admin\" #{:admin} \"" ref "\" #{:admin}}}"))
            msgs (map :message errors)]
        (is (some #(str/includes? % (str "a control is ONE element; [*] on '" seg "' names every match")) msgs)
            (pr-str msgs))))
    (testing (str label " in a :cells element row")
      (let [{:keys [errors]} (validate-text (str "{:expectations/version 1
                                                  :default {:expect :denied/redirect :element :denied/absent}
                                                  " classes "
                                                  :cells [{:element \"" ref "\" :subject :guest :expect :denied/absent}]}"))
            e (first (filter #(= :expectations/unknown-element (:type %)) errors))]
        (is (some? e) (pr-str errors))
        (is (str/includes? (:message e) (str "[*] on '" seg "'")))
        (is (= 5 (get-in e [:def-site :line])) "the row's own line (the classes take lines 3-4)"))))
  (testing "a plain address and an indexed one stay legal"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1
                                                :default {:expect :denied/redirect :element :denied/absent}
                                                " classes "
                                                :cells [{:element \"Admin.user-table\" :subject :guest :expect :denied/absent}
                                                        {:element \"Admin.user-table[2]\" :subject :member :expect :denied/absent}]}"))]
      (is (not-any? #(str/includes? (:message %) "[*]") errors) (pr-str errors)))))

;; -----------------------------------------------------------------------------
;; sl-s6lj (2): ONE class-slot rule — page slots page classes, control
;; slots element classes, a class with no :web signature fits neither
;; -----------------------------------------------------------------------------

(def ^:private three-kinds
  ":denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:url-not :region :region-visible \"Login\"}}}
                    :denied/absent {:desc \"a\" :signatures {:web {:element-absent true}}}
                    :denied/silent {:desc \"no web signature\" :signatures {:api {:status 403}}}}")

(defn- slot-errors [text]
  (filter #(#{:expectations/not-a-page-class :expectations/not-an-element-class} (:type %))
          (:errors (validate-text text))))

(deftest every-class-slot-takes-a-class-of-its-kind
  (testing "a page default naming an element class, at its line"
    (let [es (slot-errors (str "{:expectations/version 1\n :default {:expect :denied/absent}\n " three-kinds "}"))]
      (is (= [:expectations/not-a-page-class] (mapv :type es)) (pr-str es))
      (is (= 2 (get-in (first es) [:def-site :line])))
      (is (str/includes? (:message (first es)) ":default :expect names :denied/absent, whose :web signature reads a CONTROL, not a page"))))
  (testing "a per-subject default naming a class with no :web signature"
    (let [es (slot-errors (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n :defaults {:member {:expect :denied/silent}}\n " three-kinds "}"))]
      (is (= [:expectations/not-a-page-class] (mapv :type es)) (pr-str es))
      (is (str/includes? (:message (first es)) ":defaults :member :expect names :denied/silent, which has no :web signature"))
      (is (= 3 (get-in (first es) [:def-site :line])))))
  (testing "a page cell row naming an element class, and a control row naming a page class"
    (let [es (slot-errors (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " three-kinds
                               "\n :allowed {\"Admin\" #{:admin} \"Nav.admin-link\" #{:admin}}"
                               "\n :cells [{:region \"Admin\" :subject :guest :expect :denied/absent}\n {:element \"Nav.admin-link\" :subject :guest :expect :denied/redirect}]}"))]
      (is (= #{:expectations/not-a-page-class :expectations/not-an-element-class} (set (map :type es))) (pr-str es))
      (is (some #(str/includes? (:message %) "cell row for the page \"Admin\" names :denied/absent") es))
      (is (some #(str/includes? (:message %) "cell row for \"Nav.admin-link\" names :denied/redirect") es))))
  (testing "an element default naming a page class (the old hand-written check, now the one rule)"
    (let [es (slot-errors (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/redirect}\n " three-kinds "}"))]
      (is (= [:expectations/not-an-element-class] (mapv :type es)) (pr-str es))))
  (testing "a set mixing kinds names only the offending member"
    (let [es (slot-errors (str "{:expectations/version 1\n :default {:expect #{:denied/redirect :denied/absent}}\n " three-kinds "}"))]
      (is (= [:denied/absent] (mapv :class es)) (pr-str es))))
  (testing "undeclared classes and :allowed are the other lints' — never reported twice"
    (let [es (slot-errors (str "{:expectations/version 1\n :default {:expect :denied/nope}\n " three-kinds "}"))]
      (is (empty? es))))
  (testing "the fixture file is clean"
    (is (= [] (:errors (x/validate (:ok (x/read-file (str root "expectations.edn"))) (ctx)))))))

(deftest the-class-slot-spec-fails-loudly-when-the-class-table-is-not-bound
  ;; Tower's condition: the spec is valid only while validate binds the
  ;; table; called directly it throws, never passes
  (let [e (try (s/valid? ::xspec/class-slots {:default {:expect :denied/absent}}) nil
               (catch clojure.lang.ExceptionInfo e e))]
    (is (= :expectations-spec/unbound (:type (ex-data e))) (pr-str e))))

;; -----------------------------------------------------------------------------
;; sl-s6lj (1): a page row that could never run is a planning error
;; -----------------------------------------------------------------------------

(deftest an-inert-page-row-is-a-planning-error
  (testing "a page under :not-checked"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes
                                               "\n :allowed {\"Admin\" #{:admin}}"
                                               "\n :not-checked {\"Dashboard\" \"no cold door\"}"
                                               "\n :cells [{:region \"Dashboard\" :subject :guest :expect :denied/redirect}]}"))
          e (first (filter #(= :expectations/inert-row (:type %)) errors))]
      (is (some? e) (pr-str errors))
      (is (str/includes? (:message e) "Dashboard is declared not checked"))
      (is (= 7 (get-in e [:def-site :line])) "the row's own line")))
  (testing "a page :allowed never mentions"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes
                                               "\n :allowed {\"Admin\" #{:admin}}"
                                               "\n :cells [{:region \"Dashboard\" :subject :guest :expect :denied/redirect}]}"))
          e (first (filter #(= :expectations/inert-row (:type %)) errors))]
      (is (some? e) (pr-str errors))
      (is (str/includes? (:message e) ":allowed never mentions Dashboard"))))
  (testing "a control row :allowed does not list stays legal (sl-ilq3)"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect :element :denied/absent}\n " classes
                                               "\n :allowed {\"Admin\" #{:admin}}"
                                               "\n :cells [{:element \"Nav.dashboard-link\" :subject :guest :expect :denied/absent}]}"))]
      (is (not-any? #(= :expectations/inert-row (:type %)) errors) (pr-str errors)))))

;; -----------------------------------------------------------------------------
;; sl-s6lj (4), sl-mgkv: the docs' samples use only classes they declare, and
;; the real validator accepts both (the guide's small one, the details page's
;; full one) against a glossary that has the names they use
;; -----------------------------------------------------------------------------

(def ^:private docs-sample-root "test/fixtures/denials-docs-sample/sl/")

(defn- docs-sample-ctx []
  {:intents (:ok (loader/load-all-intents (str docs-sample-root "glossary/intents")))
   :glossary (:ok (glossary/load-all-glossaries-strict
                   {:subjects (str docs-sample-root "glossary/subjects.edn")
                    :intents (str docs-sample-root "glossary/intents")}))
   :interfaces {:web {:type :web :adapter :etaoin}}
   :costumes {}
   :macro-registry (:registry (macros/load-registries [(str docs-sample-root "macros/member.ini")]))
   :macros-enabled? true})

(defn- docs-sample
  "The first expectations block on a docs page, as text."
  [page]
  (let [doc (slurp page)
        start (str/index-of doc "```clojure\n{:expectations/version 1")]
    (assert start (str page " has no sample expectations block"))
    (subs doc (+ start (count "```clojure\n")) (str/index-of doc "\n```" start))))

(deftest the-docs-samples-validate
  (doseq [page ["docs/derived-denials.md" "docs/derived-denials-details.md"]]
    (testing page
      (let [body (docs-sample page)
            data (clojure.edn/read-string body)
            used (set (concat [(get-in data [:default :expect]) (get-in data [:default :element])]
                              (map :expect (:cells data))))]
        (is (every? #(contains? (:denial-classes data) %) used)
            (str "the sample names a class it does not declare: " (pr-str (remove (set (keys (:denial-classes data))) used))))
        (let [dir (fs/create-temp-dir {:prefix "sl-docs-sample"})
              path (str (fs/path dir x/file-name))
              _ (spit path body)
              read (x/read-file path)]
          (is (nil? (:error read)) (pr-str (:error read)))
          (when-not (:error read)
            (let [{:keys [errors warnings]} (x/validate (:ok read) (docs-sample-ctx))]
              (is (= [] (vec errors)) (pr-str errors))
              (is (= [] (vec warnings)) (pr-str warnings))))))))
  (testing "the guide's sample is the smaller one: no :cells, and fewer classes than the full sample"
    (let [guide (clojure.edn/read-string (docs-sample "docs/derived-denials.md"))
          full (clojure.edn/read-string (docs-sample "docs/derived-denials-details.md"))]
      (is (not (contains? guide :cells)))
      (is (contains? full :cells))
      (is (< (count (:denial-classes guide)) (count (:denial-classes full)))))))

;; -----------------------------------------------------------------------------
;; sl-zg4q: a zero index names no member — refused at load like any malformed ref
;; -----------------------------------------------------------------------------

(deftest a-zero-index-control-is-refused-at-load
  (doseq [ref ["Admin.user-table[0]" "Admin.rows[-0].edit"]]
    (testing ref
      (let [{:keys [errors]} (validate-text (str "{:expectations/version 1
                                                  :default {:expect :denied/redirect :element :denied/absent}
                                                  " classes "
                                                  :cells [{:element \"" ref "\" :subject :guest :expect :denied/absent}]}"))
            e (first (filter #(= :expectations/unknown-element (:type %)) errors))]
        (is (some? e) (pr-str errors))
        (is (str/includes? (str (:message e)) "intent indices are 1-based") (pr-str e))))))

;; -----------------------------------------------------------------------------
;; sl-jigp: every key the file does not read, at every level
;; -----------------------------------------------------------------------------

(def ^:private row "{:region \"Admin\" :subject :guest :expect :denied/redirect}")

(deftest an-unknown-key-is-refused-where-it-sits
  (doseq [[label text path msg]
          [[":cell for :cells drops every graded row"
            (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes "\n :cell [" row "]}")
            [:cell] "expectations.edn has unknown key :cell — expectations.edn takes"]
           ["a row's :interfce would widen it to every instance"
            (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes
                 "\n :cells [{:region \"Admin\" :subject :guest :interfce :web :expect :denied/redirect}]}")
            [:cells 0 :interfce] "did you mean :interface?"]
           ["a :default typo"
            (str "{:expectations/version 1\n :default {:expect :denied/redirect :expct :denied/x}\n " classes "}")
            [:default :expct] "[:default] has unknown key :expct"]
           ["a class's :signature"
            (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n"
                 " :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}\n"
                 "                  :denied/other {:desc \"o\" :signature {:web {:element-absent true}}}}}")
            [:denial-classes :denied/other :signature] "did you mean :signatures?"]
           ["a :defaults row"
            (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n " classes
                 "\n :defaults {:guest {:expekt :denied/redirect}}}")
            [:defaults :guest :expekt] "[:defaults :guest] has unknown key :expekt"]]]
    (testing label
      (let [{:keys [errors]} (validate-text text)
            es (filter #(= :expectations/unknown-key (:type %)) errors)]
        (is (= [path] (mapv :path es)) (pr-str errors))
        (is (str/includes? (str (:message (first es))) msg) (:message (first es)))
        (is (some? (get-in (first es) [:def-site :line])) "the key's own line"))))
  (testing "example 09's file reads clean"
    (is (= [] (filter #(= :expectations/unknown-key (:type %))
                      (:errors (validate-text (slurp (str root "expectations.edn")))))))))

;; -----------------------------------------------------------------------------
;; sl-l4i6: the two class-kind holes
;; -----------------------------------------------------------------------------

(deftest cells-as-a-list-is-refused
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n "
                                             classes "\n :cells (" row ")}"))]
    (is (= [:expectations/invalid-cells] (types errors)))
    (is (str/includes? (:message (first errors)) ":cells is a list; write it as a vector"))))

(deftest a-class-mixing-page-and-element-conditions-is-refused
  (doseq [[label web] [["in one map" "{:region-visible \"Login\" :element-absent true}"]
                       ["across :any-of" "{:any-of [{:region-visible \"Login\"} {:element-absent true}]}"]]]
    (testing label
      (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n"
                                                 " :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}\n"
                                                 "                  :denied/both {:desc \"b\" :signatures {:web " web "}}}}"))
            e (first (filter #(= :expectations/mixed-signature (:type %)) errors))]
        (is (some? e) (pr-str errors))
        (is (= :denied/both (:class e)))
        (is (str/includes? (:message e) "a class is a page refusal or an element refusal, not both"))))))

;; -----------------------------------------------------------------------------
;; sl-5a31: a class name is namespaced
;; -----------------------------------------------------------------------------

(deftest a-bare-class-name-is-refused-with-the-namespaced-spelling
  (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :redirect}\n"
                                             " :denial-classes {:redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}}}"))
        e (first (filter #(= :expectations/unqualified-class (:type %)) errors))]
    (is (some? e) (pr-str errors))
    (is (str/includes? (:message e) "denial class :redirect needs a namespace, like :denied/redirect")))
  (testing "a reserved bare word keeps its own message"
    (let [{:keys [errors]} (validate-text (str "{:expectations/version 1\n :default {:expect :denied/redirect}\n"
                                               " :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}\n"
                                               "                  :present {:desc \"p\" :signatures {:web {:element-absent true}}}}}"))]
      (is (some #(str/includes? (str (:message %)) ":present is a control's answer") errors))
      (is (not-any? #(= :expectations/unqualified-class (:type %)) errors)))))
