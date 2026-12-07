(ns setup
  "Run-level orchestration for the access fixture project (sl-93gh): starts
   the bundled fixture server with the `:access` page set, on the port the
   config's :base-url names (so the config is the one place a port lives),
   and stops it when the group ends.

   Two accounts, one per logged-in user type: uma (user), ada (admin),
   password `secret`. The tokens are the door for a login that is not the
   form (GET /access/enter/token-ada); nothing in this project uses them
   yet."
  (:require [org.httpkit.server :as http]
            ;; Side-effect: registers the :access page family.
            [shiftlefter.demo.fixture.access]
            [shiftlefter.demo.fixture.handler :as fh]))

(def ^:private fixture
  {:pages [:access]
   :users {"uma" {:password "secret" :role :user}
           "ada" {:password "secret" :role :admin}}
   :behaviors {:access {:tokens {"token-uma" "uma" "token-ada" "ada"}}}})

(defn- start-access
  [config]
  (let [base-url (get-in config [:interfaces :web :config :base-url])
        port     (.getPort (java.net.URI. base-url))
        stop!    (http/run-server (fh/build-handler fixture) {:ip "127.0.0.1" :port port})]
    {:stop (fn [] (stop! :timeout 100))}))

(def setups
  [{:label    "access"
    :start    start-access
    :features ["features/access.feature"]}])
