Feature: Member

  Scenario: A member signs in and lands on the dashboard
    Given :member/alice opens the browser to Login
    When :member/alice fills Login.email with 'alice@example.com'
    And :member/alice fills Login.password with 'correct horse'
    And :member/alice clicks Login.submit
    Then :member/alice should be on Dashboard
    And :member/alice should see Dashboard.greeting

  Scenario: A member reads an article by affordance
    Given :member/alice opens the browser to Dashboard
    When :member/alice clicks Dashboard.first-article
    Then :member/alice should be on Article
    And :member/alice should see Article.title
