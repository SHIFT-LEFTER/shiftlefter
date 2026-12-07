(ns shiftlefter.demo.fixture.access-test
  "Default-suite tests for the access page set (sl-93gh), over plain HTTP: what
   every page serves to every role (status, where a redirect goes, the markers
   in the body), the controls per role, the state Confirm needs, the token
   door (present only on a server started with tokens) and the
   refusal-ends-session knob. No browser: the pages' scripts (flash, late,
   restless) are proven live in examples/derived_denials_e2e_test, on the
   shipped example 09."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.demo.fixture.access]
            [shiftlefter.demo.fixture.server :as server]))

(def ^:private users
  {"uma" {:password "secret" :role :user}
   "ada" {:password "secret" :role :admin}})

(defn- request
  "One HTTP exchange, redirects NOT followed. → {:status :location :cookie :body}
   (`:cookie` is the Set-Cookie header, whole). No keep-alive (sl-7hb1)."
  [method url {:keys [cookie form]}]
  (let [conn (doto ^java.net.HttpURLConnection (.openConnection (java.net.URL. url))
               (.setInstanceFollowRedirects false)
               (.setRequestMethod method)
               (.setRequestProperty "Connection" "close"))]
    (when cookie (.setRequestProperty conn "Cookie" cookie))
    (when (= "POST" method)
      (.setDoOutput conn true)
      (.setRequestProperty conn "Content-Type" "application/x-www-form-urlencoded")
      (with-open [out (.getOutputStream conn)]
        (.write out (.getBytes (str form) "UTF-8"))))
    (let [status (.getResponseCode conn)]
      {:status status
       :location (.getHeaderField conn "Location")
       :cookie (.getHeaderField conn "Set-Cookie")
       :body (try (slurp (if (< status 400) (.getInputStream conn) (.getErrorStream conn)))
                  (catch Exception _ nil))})))

(defn- with-access
  "Run `(f base-url)` against a server serving only the access set."
  ([f] (with-access {} f))
  ([access-behaviors f]
   (server/with-fixture-server {:pages [:access] :users users :behaviors {:access access-behaviors}}
     (fn [{:keys [base-url]}] (f base-url)))))

(defn- login!
  "Log `username` in through the form; → the Cookie header value to send."
  [base username]
  (let [{:keys [status location cookie]}
        (request "POST" (str base "/access/login") {:form (str "username=" username "&password=secret")})]
    (assert (= [302 "/access"] [status location]) (str "login failed for " username))
    (first (str/split cookie #";"))))

(defn- sessions
  "{:guest nil :user cookie :admin cookie} on the server at `base`."
  [base]
  {:guest nil :user (login! base "uma") :admin (login! base "ada")})

(defn- get-as [base cookies role path]
  (request "GET" (str base path) {:cookie (get cookies role)}))

(defn- has? [body id] (str/includes? (str body) (str "id=\"" id "\"")))

(defn- outcome
  "A page's answer in one word-pair: [:shown marker-present?] or [:to location]."
  [{:keys [status location body]} marker]
  (if (= 302 status) [:to location] [:shown (has? body marker)]))

(deftest every-page-as-every-role
  (with-access
    (fn [base]
      (let [cookies (sessions base)
            answer (fn [role path marker] (outcome (get-as base cookies role path) marker))
            login [:to "/access/login"]
            forbidden [:to "/access/forbidden"]
            shown [:shown true]]
        (doseq [[path marker expected]
                [["/access" "home-heading" {:guest shown :user shown :admin shown}]
                 ["/access/login" "login-heading" {:guest shown :user shown :admin shown}]
                 ["/access/forbidden" "forbidden-heading" {:guest shown :user shown :admin shown}]
                 ["/access/members" "members-welcome" {:guest login :user shown :admin shown}]
                 ["/access/admin" "admin-panel" {:guest login :user forbidden :admin shown}]
                 ["/access/preview" "preview-content" {:guest shown :user shown :admin shown}]
                 ["/access/late" "late-content" {:guest login :user shown :admin shown}]
                 ["/access/retired" "none" {:guest login :user forbidden :admin forbidden}]
                 ["/access/confirm" "confirm-summary" {:guest login :user [:to "/access/members"] :admin [:to "/access/members"]}]
                 ["/access/restless" "restless-content" {:guest shown :user shown :admin shown}]
                 ["/access/stuck" "stuck-spinner" {:guest shown :user shown :admin shown}]]
                role [:guest :user :admin]]
          (testing (str path " as " (name role))
            (is (= (get expected role) (answer role path marker)))))))))

(deftest reports-refuses-in-place-and-keeps-its-own-heading
  (with-access
    (fn [base]
      (let [cookies (sessions base)]
        (testing "admin: the heading and the table, no access error"
          (let [{:keys [status body]} (get-as base cookies :admin "/access/reports")]
            (is (= 200 status))
            (is (= [true true false] (mapv #(has? body %) ["reports-heading" "reports-table" "access-error"])))))
        (doseq [role [:guest :user]]
          (testing (str (name role) ": same address, the nav, the page's OWN heading still there, the access error beside it (the hard case: only trying refusals first reads this right)")
            (let [{:keys [status location body]} (get-as base cookies role "/access/reports")]
              (is (= [200 nil] [status location]))
              (is (= [true true true false]
                     (mapv #(has? body %) ["access-nav" "reports-heading" "access-error" "reports-table"]))))))))))

(deftest controls-per-role
  (with-access
    (fn [base]
      (let [cookies (sessions base)
            ids (fn [role path candidates]
                  (let [body (:body (get-as base cookies role path))]
                    (set (filter #(has? body %) candidates))))
            nav ["nav-home" "nav-members" "nav-admin" "nav-login" "nav-logout"]]
        (testing "the nav, a shared region on every page"
          (doseq [path ["/access" "/access/forbidden" "/access/reports"]]
            (is (= #{"nav-home" "nav-login"} (ids :guest path nav)) path)
            (is (= #{"nav-home" "nav-members" "nav-logout"} (ids :user path nav)) path)
            (is (= #{"nav-home" "nav-members" "nav-admin" "nav-logout"} (ids :admin path nav)) path)))
        (testing "Members: the audit link is admin's; the invite button is rendered for both, disabled for user"
          (let [user (:body (get-as base cookies :user "/access/members"))
                admin (:body (get-as base cookies :admin "/access/members"))]
            (is (= [false true] [(has? user "members-audit") (has? admin "members-audit")]))
            (is (str/includes? user "id=\"members-invite\" disabled>"))
            (is (str/includes? admin "id=\"members-invite\">"))
            (testing "the archive button is aria-disabled for both, with no native disabled state (sl-d5c4's pin)"
              (is (str/includes? user "id=\"members-archive\" aria-disabled=\"true\">"))
              (is (str/includes? admin "id=\"members-archive\" aria-disabled=\"true\">")))))
        (testing "Late: the export button is in admin's page only"
          (is (= #{"late-content"} (ids :user "/access/late" ["late-content" "late-export"])))
          (is (= #{"late-content" "late-export"} (ids :admin "/access/late" ["late-content" "late-export"]))))))))

(deftest the-page-scripts-carry-their-timings
  (testing "defaults"
    (with-access
      (fn [base]
        (let [cookies (sessions base)]
          (is (str/includes? (:body (get-as base cookies :guest "/access/preview")) "location.replace('/access/login');},250);"))
          (is (not (str/includes? (:body (get-as base cookies :user "/access/preview")) "location.replace"))
              "only the refused type's page moves")
          (is (str/includes? (:body (get-as base cookies :admin "/access/late")) "'late-content').hidden=false;},1000);"))
          (is (str/includes? (:body (get-as base cookies :admin "/access/late")) "'late-export').hidden=false;},3000);"))
          (is (str/includes? (:body (get-as base cookies :guest "/access/restless")) "},400);"))))))
  (testing "overridden in :behaviors :access"
    (with-access {:flash-ms 90 :restless-ms 70}
      (fn [base]
        (is (str/includes? (:body (request "GET" (str base "/access/preview") {})) "},90);"))
        (is (str/includes? (:body (request "GET" (str base "/access/restless") {})) "},70);"))))))

(deftest confirm-is-reached-only-through-state
  (with-access
    (fn [base]
      (let [cookie (login! base "uma")
            confirm #(outcome (request "GET" (str base "/access/confirm") {:cookie cookie}) "confirm-summary")]
        (is (= [:to "/access/members"] (confirm)) "cold")
        (is (= [302 "/access/confirm"]
               ((juxt :status :location) (request "POST" (str base "/access/draft") {:cookie cookie :form ""}))))
        (is (= [:shown true] (confirm)) "after starting a draft")
        (is (= [302 "/access/login"]
               ((juxt :status :location) (request "POST" (str base "/access/draft") {:form ""})))
            "a guest cannot start one")))))

(deftest login-and-logout
  (with-access
    (fn [base]
      (testing "a wrong password stays on the form with an error and no session"
        (let [{:keys [status body]} (request "POST" (str base "/access/login") {:form "username=uma&password=wrong"})]
          (is (= 200 status))
          (is (has? body "login-error"))))
      (testing "logout ends the session"
        (let [cookie (login! base "uma")
              members #(:status (request "GET" (str base "/access/members") {:cookie cookie}))]
          (is (= 200 (members)))
          (is (= [302 "/access/login"]
                 ((juxt :status :location) (request "GET" (str base "/access/logout") {:cookie cookie}))))
          (is (= 302 (members))))))))

(deftest a-logged-in-user-with-no-role-is-a-user
  (testing "the flat name->password form, as every other fixture page uses it"
    (server/with-fixture-server {:pages [:access] :users {"alice" "secret"}}
      (fn [{:keys [base-url]}]
        (let [{:keys [cookie]} (request "POST" (str base-url "/access/login") {:form "username=alice&password=secret"})
              cookie (first (str/split cookie #";"))]
          (is (= 200 (:status (request "GET" (str base-url "/access/members") {:cookie cookie}))))
          (is (= [302 "/access/forbidden"]
                 ((juxt :status :location) (request "GET" (str base-url "/access/admin") {:cookie cookie})))))))))

(deftest the-token-door-exists-only-when-the-server-is-started-with-tokens
  (testing "started with tokens"
    (with-access {:tokens {"token-ada" "ada"}}
      (fn [base]
        (let [{:keys [status location cookie]} (request "GET" (str base "/access/enter/token-ada") {})]
          (is (= [302 "/access/members"] [status location]))
          (is (str/starts-with? cookie "fixture-session=token-ada;"))
          (is (str/includes? cookie "Max-Age=86400") "the cookie outlives the browser"))
        (is (= 200 (:status (request "GET" (str base "/access/admin") {:cookie "fixture-session=token-ada"})))
            "a cookie carrying a seeded token is a login, with the user's role")
        (is (= 404 (:status (request "GET" (str base "/access/enter/nope") {}))) "an unknown token")
        (is (= 302 (:status (request "GET" (str base "/access/admin") {:cookie "fixture-session=nope"}))))
        (testing "a token session carries state like any other"
          (request "POST" (str base "/access/draft") {:cookie "fixture-session=token-ada" :form ""})
          (is (= 200 (:status (request "GET" (str base "/access/confirm") {:cookie "fixture-session=token-ada"}))))))))
  (testing "started without tokens: no such address, and the cookie is nothing"
    (with-access
      (fn [base]
        (is (= 404 (:status (request "GET" (str base "/access/enter/token-ada") {}))))
        (is (= [302 "/access/login"]
               ((juxt :status :location) (request "GET" (str base "/access/admin") {:cookie "fixture-session=token-ada"}))))))))

(deftest a-refusal-ends-the-session-only-when-asked
  (let [refused-then-members
        (fn [base path]
          (let [cookie (login! base "uma")
                refusal (request "GET" (str base path) {:cookie cookie})]
            {:refusal ((juxt :status :location) refusal)
             :cleared? (boolean (some-> (:cookie refusal) (str/includes? "Max-Age=0")))
             :members-after (:status (request "GET" (str base "/access/members") {:cookie cookie}))}))]
    (testing "off (the default): refused, and still logged in"
      (with-access
        (fn [base]
          (is (= {:refusal [302 "/access/forbidden"] :cleared? false :members-after 200}
                 (refused-then-members base "/access/admin"))))))
    (testing "on: every refusal shape logs the user out"
      (with-access {:refusal-ends-session? true}
        (fn [base]
          (is (= {:refusal [302 "/access/forbidden"] :cleared? true :members-after 302}
                 (refused-then-members base "/access/admin")) "sent to the forbidden page")
          (is (= {:refusal [200 nil] :cleared? true :members-after 302}
                 (refused-then-members base "/access/reports")) "refused in place")
          (is (= {:refusal [302 "/access/forbidden"] :cleared? true :members-after 302}
                 (refused-then-members base "/access/retired")))
          (testing "being let in ends nothing"
            (let [cookie (login! base "ada")]
              (request "GET" (str base "/access/admin") {:cookie cookie})
              (is (= 200 (:status (request "GET" (str base "/access/reports") {:cookie cookie})))))))))))
