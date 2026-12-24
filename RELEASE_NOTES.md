## Bug Fixes

### Logging Out with OIDC

- Fixed **Log out** appearing to do nothing when signing out redirects to your identity provider: you were logged out, but the page didn't change until it was refreshed
- Fixed the same problem for **Log out everywhere** and for connecting an OIDC account on the **Settings** page

## Improvements

### Memory Usage

- Reduced memory usage when idle, from ~1200MB to under 500MB in testing with a 2GB limit
   - Memory usage will still rise when the application is busy, but is now released after a minute or two without activity
   - The maximum memory available to the application has not changed, so there is no impact to large imports/exports
   - No configuration changes are needed, and any heap options you have set in `JDK_JAVA_OPTIONS` still take priority
- Added a CPU limit of `2.0` to the example `docker-compose` file
