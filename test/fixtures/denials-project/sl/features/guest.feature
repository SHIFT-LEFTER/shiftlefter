Feature: Guest

  # Navigation is an arrival, never success: opening /admin earns the guest
  # nothing at Admin; `should be on Login` earns Login.
  Scenario: A guest who opens the admin URL is sent to login
    Given :guest opens the browser to Admin
    Then :guest should be on Login
    And :guest should see Login.email
