## New Features

### API Keys

- Added the ability for users to generate an API key to use the endpoints through scripts

## Bug Fixes

### Logging Out with OIDC

- Fixed **Log out** appearing to do nothing when signing out redirects to your identity provider: you were logged out, but the page didn't change until it was refreshed

## Improvements

### Memory Usage

- Reduced memory usage when idle, from ~1200MB to under 500MB in testing with a 2GB limit
   - Memory usage will still rise when the application is busy, but is now released after a minute or two without activity
   - The maximum memory available to the application has not changed, so there is no impact to large imports/exports
