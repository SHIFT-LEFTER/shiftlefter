Feature: The access fixture

  Scenario: A guest reads the public page
    Given :guest opens the browser to Home
    Then :guest should be on Home
    And :guest should see Nav.login

  Scenario: Confirm is reached through state, not by its address
    Given :user/uma logs in +
    When :user/uma opens the browser to Members
    And :user/uma clicks Members.startDraft
    Then :user/uma should be on Confirm
    And :user/uma should see Confirm.summary
