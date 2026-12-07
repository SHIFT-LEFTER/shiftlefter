Feature: Admin

  Scenario: An admin reviews the user table
    Given :admin opens the browser to Admin
    Then :admin should see Admin.user-table
    When :admin clicks Nav.admin-link
