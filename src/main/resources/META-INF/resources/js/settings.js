/*
 * Settings page behaviour (extracted from settings.html so it rides the immutable, content-hashed
 * cache instead of being re-parsed on every no-cache navigation).
 *
 * Served as /js/settings.<hash>.js in production (hashed + `immutable` in the Dockerfile, baked into
 * AppInfo.jsSettingsFile) and /js/settings.js in dev. Loaded only on the settings page, as a classic
 * script INSIDE layout.html's `{#insert body}` — which means it actually runs BEFORE the shared
 * /js/app.js, not after: app.js is the next <script> tag once that whole insertion closes, positioned
 * there deliberately so IT sees a fully-parsed <body> (see its own header comment). Anything here that
 * needs a window.Diurnal.* helper at CALL time (not just from inside a listener callback that fires
 * later, by which point app.js has long since run) must go inside the DOMContentLoaded block near the
 * numeric-preference wiring — see the comment there for why plain top-level won't do. Every control is
 * otherwise wired via addEventListener at the bottom of this file — none of the markup carries inline
 * on*= handlers.
 */

// Flash a status indicator: set its text, colour it green (success) or red (error), fade it in,
// and schedule the fade-out — errors linger longer (4s vs 2s) so they can actually be read. The
// ONE implementation behind the Account card's #account-status line and every [data-saved] card
// indicator, so their timing/colours can never drift apart.
function flashStatus(el, message, isError) {
    // A raw `textContent =` write is one of the "plain fetch, no htmx swap" paths, so none of app.js's
    // htmx:afterSwap passes see it — and `.js-digits` could not help even if the span carried it, since
    // localizeDigitsIn marks an element `data-digits-done` and never walks it twice. So the digits are
    // localized on the STRING here, exactly as Diurnal.bannerHtml does for the same reason. It matters:
    // these messages are the preference rejections, and several quote their bound ("must be between 2 and
    // 50 characters"), which otherwise showed Latin digits beside a card of Eastern Arabic-Indic ones.
    // The bidi half is `.js-phrase` in partials/card-header.html, which is CSS-only and survives the write.
    el.textContent = window.Diurnal.localizeDigits(message)
    el.classList.toggle('text-success', !isError)
    el.classList.toggle('text-danger', isError)
    el.classList.add('opacity-100')
    clearTimeout(el._hideTimer)
    el._hideTimer = setTimeout(function () { el.classList.remove('opacity-100') }, isError ? 4000 : 2000)
}

// Account card status line: green "Saved" or a red error, shown in the SAME header slot so
// an error never nudges the layout.
function showAccountStatus(message, isError) {
    flashStatus(document.getElementById('account-status'), message, isError)
}

// Swap the two states of an in-place view↔edit/confirm field (the display-name row, the
// "log out everywhere" row): hide one, reveal the other. These rows borrow the `.dt-*` button
// chrome but are NOT table rows, so the shared dtStartEdit/dtCancelEdit toggles (which also apply
// the .dt-row-* highlight classes) deliberately don't apply — the ring lives in the markup's
// .settings-field-edit/.settings-field-confirm classes instead.
function swapField(hideId, showId) {
    document.getElementById(hideId).classList.add('hidden')
    document.getElementById(showId).classList.remove('hidden')
}

window.startEditDisplayName = function () {
    swapField('display-name-view', 'account-form')
    const input = document.getElementById('displayName')
    input.focus()
    input.select()
}

window.cancelEditDisplayName = function () {
    swapField('account-form', 'display-name-view')
    document.getElementById('displayName').value =
        document.getElementById('display-name-text').textContent
}

// "Log out everywhere" in-place confirm (mirrors the data-table delete-confirm): the trigger
// reveals a red-ringed confirm state; Cancel restores the resting view. The confirm itself is a
// plain POST form, so submitting it navigates through the server's 303 redirect to /login.
window.armLogoutAll = function () {
    swapField('logout-all-view', 'logout-all-confirm')
}

window.cancelLogoutAll = function () {
    swapField('logout-all-confirm', 'logout-all-view')
}

document.getElementById('display-name-edit-btn').addEventListener('click', window.startEditDisplayName)
document.getElementById('display-name-cancel-btn').addEventListener('click', window.cancelEditDisplayName)
document.getElementById('logout-all-arm-btn').addEventListener('click', window.armLogoutAll)
document.getElementById('logout-all-cancel-btn').addEventListener('click', window.cancelLogoutAll)

// Saving a display name that is identical to the stored one is not a change, so it must not reach
// the backend: close the editor and stop there. htmx:confirm is the last hook before the request is
// issued and cancelling it there covers every way the form can be submitted (the Save button, Enter
// in the field), unlike intercepting one control's click.
document.getElementById('account-form').addEventListener('htmx:confirm', function (e) {
    const stored = document.getElementById('display-name-text').textContent.trim()
    if (document.getElementById('displayName').value.trim() === stored) {
        e.preventDefault()
        window.cancelEditDisplayName()
    }
})

document.getElementById('account-form').addEventListener('htmx:afterRequest', function (e) {
    if (e.detail.successful) {
        const newName = document.getElementById('displayName').value.trim()
        document.getElementById('display-name-text').textContent = newName
        const navDesktop = document.getElementById('nav-display-name')
        if (navDesktop) {navDesktop.textContent = newName}
        const navMobile = document.getElementById('nav-display-name-mobile')
        if (navMobile) {navMobile.textContent = newName}
        window.cancelEditDisplayName()
        showAccountStatus(window.Diurnal.i18n.saved, false)
    }
})

// ── Password change ──────────────────────────────────────────────
// A three-step in-place flow that never moves the surrounding controls: view → enter the
// CURRENT password (step 1) → enter the new password (step 2) → re-enter to confirm (step 3).
// Every step occupies the exact same slot as the read-mode value (all share `.settings-field`),
// so the row never grows or reflows. The current password is required so a hijacked session
// cannot silently reset it; the server verifies it on the final POST.

// The whole flow only renders for local accounts (canChangePassword) — an OIDC-only account has
// no password rows at all, so skip this block entirely rather than crash on the missing elements.
;(function () {
    if (!document.getElementById('password-view')) { return }

    const passwordEls = {
        view:       document.getElementById('password-view'),
        currentForm: document.getElementById('password-current-form'),
        newForm:    document.getElementById('password-new-form'),
        confirm:    document.getElementById('password-confirm-form')
    }

    // The "Next"/"Save" button of each step, gated below so a step can't be advanced until its field
    // is correctly filled (current: non-empty; new: meets every requirement; confirm: matches new).
    const passwordBtns = {
        current: passwordEls.currentForm.querySelector('button[type="submit"]'),
        new:     passwordEls.newForm.querySelector('button[type="submit"]'),
        confirm: passwordEls.confirm.querySelector('button[type="submit"]')
    }
    const newPasswordTip = document.querySelector('[data-pw-tooltip][data-pw-for="newPassword"]')

    // Per-step gate predicates. These are a UX affordance only — the server re-verifies the current
    // password and the match authoritatively on the final POST, and the error banner still fires if the
    // disabled state is ever bypassed (no JS, a forced submit).
    function currentStepValid() {
        return document.getElementById('currentPassword').value.length > 0
    }
    function newStepValid() {
        const value = document.getElementById('newPassword').value
        // Fall back to non-empty if the popover is somehow absent, mirroring the server's minimum.
        if (!newPasswordTip) {return value.length > 0}
        // Evaluate the same server-rendered requirement rows the popover in app.js recolours. Read straight
        // off the DOM (no cross-file dependency, so a stale/cached app.js can't break this), applying the
        // same minLength/maxLength/differsFrom tokens — which mirror net.zodac.diurnal.text.TextConstraint.type
        // plus the partial's own differsFrom row.
        return Array.prototype.every.call(newPasswordTip.querySelectorAll('[data-pw-check]'), function (row) {
            const bound = row.getAttribute('data-pw-value')
            const type = row.getAttribute('data-pw-type')
            // Code points, like the server's TextFieldExtensions.length: `value.length` would count an emoji twice.
            if (type === 'minLength') {return Array.from(value).length >= parseInt(bound, 10)}
            if (type === 'maxLength') {return Array.from(value).length <= parseInt(bound, 10)}
            // Re-entering the current password is not a change: the server rejects it, so the step is gated
            // here too rather than letting the user reach the confirm step for nothing.
            if (type === 'differsFrom') {
                const other = document.getElementById(bound)
                return !other || value !== other.value
            }
            return true                                     // unknown token: never block
        })
    }
    function confirmStepValid() {
        const confirm = document.getElementById('confirmPassword').value
        return confirm.length > 0 && confirm === document.getElementById('pendingPassword').value
    }

    // Reflect the current field values onto the three step buttons' disabled state. Called on every
    // keystroke in the password area and after each step transition (which clears the next field).
    function syncPasswordButtons() {
        passwordBtns.current.disabled = !currentStepValid()
        passwordBtns.new.disabled = !newStepValid()
        passwordBtns.confirm.disabled = !confirmStepValid()
    }

    // Reset an input to hidden (type=password), clear its value, and restore its eye toggle to
    // the "reveal" icon.
    function resetRevealInput(input) {
        if (!input) {return}
        input.value = ''
        input.type = 'password'
        const btn = input.parentElement.querySelector('.settings-eye')
        if (btn) {setEyeState(btn, false)}
    }

    // Point an eye toggle at the correct icon: `revealed` true shows the slashed eye (click to
    // hide), false shows the plain eye (click to reveal).
    function setEyeState(btn, revealed) {
        btn.querySelector('[data-eye-show]').classList.toggle('hidden', revealed)
        btn.querySelector('[data-eye-hide]').classList.toggle('hidden', !revealed)
    }

    // Toggle an input between password/text and flip its eye icon to match.
    window.toggleReveal = function (inputId, btn) {
        const input = document.getElementById(inputId)
        const revealed = input.type === 'password'
        input.type = revealed ? 'text' : 'password'
        setEyeState(btn, revealed)
    }

    // Show step 1 (current password) and hide the other password states. Used both when opening
    // the editor and (belt-and-braces) if the final POST ever rejects the current password.
    function showCurrentStep() {
        passwordEls.view.classList.add('hidden')
        passwordEls.newForm.classList.add('hidden')
        passwordEls.confirm.classList.add('hidden')
        passwordEls.currentForm.classList.remove('hidden')
        const input = document.getElementById('currentPassword')
        resetRevealInput(input)
        syncPasswordButtons()
        input.focus()
    }

    window.startEditPassword = function () {
        showCurrentStep()
    }

    // Cancel from any step: clear everything (including the stashed values) and return to the read
    // view.
    window.cancelEditPassword = function () {
        passwordEls.currentForm.classList.add('hidden')
        passwordEls.newForm.classList.add('hidden')
        passwordEls.confirm.classList.add('hidden')
        passwordEls.view.classList.remove('hidden')
        resetRevealInput(document.getElementById('currentPassword'))
        resetRevealInput(document.getElementById('newPassword'))
        resetRevealInput(document.getElementById('confirmPassword'))
        document.getElementById('pendingCurrent').value = ''
        document.getElementById('pendingPassword').value = ''
        syncPasswordButtons()
    }

    document.getElementById('password-edit-btn').addEventListener('click', window.startEditPassword)
    document.querySelectorAll('.password-cancel-btn').forEach(function (btn) {
        btn.addEventListener('click', window.cancelEditPassword)
    })
    document.querySelectorAll('[data-reveal-target]').forEach(function (btn) {
        btn.addEventListener('click', function () { window.toggleReveal(btn.dataset.revealTarget, btn) })
    })

    // Keep each step's button in sync as the user types (current non-empty / new meets every rule /
    // confirm matches). The confirm field also re-checks against the stashed new password.
    ;['currentPassword', 'newPassword', 'confirmPassword'].forEach(function (id) {
        document.getElementById(id).addEventListener('input', syncPasswordButtons)
    })
    syncPasswordButtons()   // reflect the initial (empty → disabled) state on first paint

    // Step 1 → 2, run only once the server has confirmed the current password: stash it for the
    // final POST and swap to the new-password input in the same slot.
    function advanceToNewPassword() {
        document.getElementById('pendingCurrent').value = document.getElementById('currentPassword').value
        passwordEls.currentForm.classList.add('hidden')
        passwordEls.newForm.classList.remove('hidden')
        const input = document.getElementById('newPassword')
        resetRevealInput(input)
        syncPasswordButtons()
        input.focus()
    }

    // The Next button on step 1 posts the current password to /internal/settings/password/verify via fetch (NOT
    // htmx): a wrong current password is an expected, handled outcome, and htmx would log every 4xx to
    // the console unsuppressably (it console.errors before the client can react). fetch keeps that 422
    // off the console while still showing the inline error, mirroring the login/register cards. Advancing
    // to step 2 is gated on the check succeeding (204): a wrong (or empty) password keeps the user here
    // with an inline error, so they never fill in the new password for nothing. This is only a UX aid —
    // updatePassword re-verifies the current password authoritatively on the final POST (the password
    // could change between steps, and a client could skip this call entirely).
    passwordEls.currentForm.addEventListener('submit', function (e) {
        e.preventDefault()
        window.Diurnal.postForm(passwordEls.currentForm, 'text/plain').then(function (resp) {
            if (resp.status === 204) {
                advanceToNewPassword()
                return undefined
            }
            return resp.text().then(function (body) {
                // The server always sends a translated sentence here; the fallback only covers an empty body.
                showAccountStatus(body || window.Diurnal.i18n.somethingWentWrong, true)
            })
        }).catch(function () {
            showAccountStatus(window.Diurnal.i18n.somethingWentWrong, true)
        })
    })

    // Step 2 → 3: validate non-empty (the only rule), stash the value for the confirm POST, then
    // swap the input for the confirm input in the same slot.
    window.submitNewPassword = function (event) {
        event.preventDefault()
        const value = document.getElementById('newPassword').value
        if (value.length === 0) {
            showAccountStatus(window.Diurnal.i18n.passwordBlank, true)
            return false
        }
        document.getElementById('pendingPassword').value = value
        passwordEls.newForm.classList.add('hidden')
        passwordEls.confirm.classList.remove('hidden')
        const input = document.getElementById('confirmPassword')
        resetRevealInput(input)
        syncPasswordButtons()
        input.focus()
        return false
    }

    passwordEls.newForm.addEventListener('submit', window.submitNewPassword)

    // Step 3 result: the final POST is fetch()-submitted too (same rationale as step 1 — keep the 422 a
    // wrong current password / mismatch returns off the console). On success (200) return to the read
    // view and flash "Saved". On failure show the server's message in red; a wrong CURRENT password can't
    // be fixed from the confirm step, so send the user back to step 1. A simple mismatch is corrected in
    // place, so the confirm field is left untouched.
    //
    // WHICH of the two it was comes off the X-Password-Error header (SettingsWebResource), never off the
    // message text: the body is a translated sentence, so the /current password/i match this used to do
    // only ever fired in English and silently stranded every other language's users on the confirm step.
    passwordEls.confirm.addEventListener('submit', function (e) {
        e.preventDefault()
        window.Diurnal.postForm(passwordEls.confirm, 'text/plain').then(function (resp) {
            if (resp.ok) {
                window.cancelEditPassword()
                showAccountStatus(window.Diurnal.i18n.saved, false)
                return undefined
            }
            const wrongCurrentPassword = resp.headers.get('X-Password-Error') === 'current'
            return resp.text().then(function (body) {
                showAccountStatus(body || window.Diurnal.i18n.passwordMismatch, true)
                if (wrongCurrentPassword) {
                    showCurrentStep()
                }
            })
        }).catch(function () {
            showAccountStatus(window.Diurnal.i18n.somethingWentWrong, true)
        })
    })
})()

// Each preference control PATCHes itself, so update the status indicator on the card that
// owns whichever control just saved. e.detail.elt is the element that issued the request
// (a radiogroup div, a <select>, a checkbox or the items-per-page field); its .card is the
// one to flash. On success it shows a green "Saved"; on a rejected value (e.g. an
// out-of-range items-per-page → 422) it shows the server's message in red. The account
// display-name save (a different endpoint) also bubbles here, but its card has no
// [data-saved] — it flashes #account-status itself — so it is ignored.
document.getElementById('prefs-form').addEventListener('htmx:afterRequest', function (e) {
    const card = e.detail.elt.closest('.card')
    const indicator = card ? card.querySelector('[data-saved]') : null
    if (!indicator) {return}
    if (e.detail.successful) {
        flashStatus(indicator, window.Diurnal.i18n.saved, false)
    } else {
        flashStatus(indicator, e.detail.xhr.responseText || window.Diurnal.i18n.couldNotSavePreference, true)
    }
})

// Cross-fade into the chosen theme using the shared applyTheme helper (layout.html).
document.getElementById('theme-options').addEventListener('change', function (e) {
    if (e.target.name === 'theme') {
        window.Diurnal.applyTheme(e.target.value, { transition: true, resetBody: true })
    }
})

// Toggle the page font live when the Font radio changes so the rest of Settings updates
// instantly (setting `.font-nova`/`.font-dyslexic` on <html>, the same classes layout.html
// renders; 'standard' clears both and falls back to the system stack).
document.getElementById('prefs-form').addEventListener('change', function (e) {
    if (e.target.name === 'font') {
        document.documentElement.classList.toggle('font-nova', e.target.value === 'nova')
        document.documentElement.classList.toggle('font-dyslexic', e.target.value === 'dyslexic')
    }
})

// ── Settings dropdowns: one hand-rolled listbox for all three ────────────
// Every dropdown on this page (timezone, language, week start) is the SAME control — a button plus a
// `role="listbox"` panel from partials/combo-field.html, styled by the `.combo-*` block in app.css.
// Not a native <select>, because the language row needs a filter box inside its popup and the browser
// owns that surface; rather than ship two kinds of dropdown that look and behave differently, all of
// them are this one and the filter box is the single thing that varies.
//
// The FIELD stays an `<input type="hidden">` with the row's own name and the auto-saving hx-patch, so
// each value posts exactly as its <select> did — choosing an option is only a matter of writing the
// value and firing `change`, and htmx sends the identical PATCH.

// Both sides of every text comparison are folded the same way: case, accents, and runs of whitespace
// (an option's rendered text carries the markup's own indentation). "espanol" must reach "Español" —
// a keyboard without the ñ is exactly the case the filter box exists for — and decomposing to NFD then
// dropping the combining marks does that without a per-language table. It is a no-op for a script that
// doesn't decompose (Arabic, Japanese), which are simply matched as typed.
function comboKey(text) {
    return text.normalize('NFD').replace(/\p{Diacritic}/gu, '').replace(/\s+/g, ' ').trim().toLowerCase()
}

// Wire one dropdown. `id` is the field's id, and every other element in the row is `${id}-*` (see the
// partial). A row with no filter box simply has no `${id}-search`/`${id}-no-matches`, which is the only
// thing the two shapes differ by.
function wireCombo(id) {
    const field = document.getElementById(id)
    const button = document.getElementById(`${id}-button`)
    const buttonLabel = document.getElementById(`${id}-button-label`)
    const panel = document.getElementById(`${id}-panel`)
    const list = document.getElementById(`${id}-list`)
    const search = document.getElementById(`${id}-search`)
    const noMatches = document.getElementById(`${id}-no-matches`)
    const options = Array.from(list.querySelectorAll('.combo-option'))
    // Where the keyboard lives while the panel is open: the filter box when there is one, the list
    // itself (tabindex="-1") otherwise. Either way ONE element owns the keys and carries
    // aria-activedescendant, so nothing below has to branch on which shape this row is.
    const keyHost = search || list
    // An option filters (and type-aheads) on its own rendered text unless the markup gave it something
    // else to match — only the language row does, since "Spanish" appears nowhere in "Español".
    const keyOf = (option) => comboKey(option.dataset.search || option.textContent)
    let typed = ''
    let typedTimer = null

    // The keyboard's current option, mirrored to aria-activedescendant: focus stays on keyHost the whole
    // time the panel is open (that is what keeps typing possible), so the ACTIVE option is the only thing
    // assistive tech has to go on. Highlighted by the same class the :hover rule paints, so an arrow-key
    // walk and a pointer hover read identically.
    function setActive(option) {
        options.forEach(function (o) { o.classList.toggle('combo-option-active', o === option) })
        if (option) {
            keyHost.setAttribute('aria-activedescendant', option.id)
            option.scrollIntoView({ block: 'nearest' })
        } else {
            keyHost.removeAttribute('aria-activedescendant')
        }
    }

    function selectedOption() {
        return options.find(function (o) { return o.dataset.value === field.value }) || null
    }

    function visible() {
        return options.filter(function (o) { return !o.hidden })
    }

    // Filter to the options matching what has been typed. Hides options rather than rebuilding the list,
    // so every option keeps its identity — the `id` aria-activedescendant points at, and the listeners
    // already bound. A no-op for a row without a filter box: nothing is ever hidden there.
    function filter() {
        if (!search) { return }
        const term = comboKey(search.value)
        let firstMatch = null
        options.forEach(function (o) {
            const matches = keyOf(o).includes(term)
            o.hidden = !matches
            if (matches && !firstMatch) { firstMatch = o }
        })
        noMatches.classList.toggle('hidden', firstMatch !== null)
        // The active option follows the filter, so Enter always takes the first thing still on screen
        // rather than whatever the arrow keys last landed on before the term changed.
        setActive(firstMatch)
    }

    function isOpen() {
        return !panel.classList.contains('hidden')
    }

    function open() {
        panel.classList.remove('hidden')
        button.setAttribute('aria-expanded', 'true')
        if (search) {
            // Every open starts from the unfiltered list, showing the whole catalogue — the box is a
            // shortcut, never a gate, so a language is always reachable by scrolling alone.
            search.value = ''
            filter()
        }
        setActive(selectedOption())
        keyHost.focus()
    }

    function close(refocus) {
        if (!isOpen()) { return }
        panel.classList.add('hidden')
        button.setAttribute('aria-expanded', 'false')
        // Focus goes back to the button for a keyboard/Escape close, but NOT for a click elsewhere on
        // the page — stealing focus there would fight whatever was just clicked.
        if (refocus) { button.focus() }
    }

    function choose(option) {
        close(true)
        // Re-picking the value already in force sends nothing at all: there is no state to save, and the
        // language row would take the page through a reload for no change (see its handler below).
        if (!option || option.dataset.value === field.value) { return }
        options.forEach(function (o) { o.setAttribute('aria-selected', String(o === option)) })
        // Server-rendered markup moved verbatim, so the closed button words the value exactly as the list
        // did — no second copy of any option's wording in JS.
        buttonLabel.innerHTML = option.querySelector('.combo-option-label').innerHTML
        field.value = option.dataset.value
        field.dispatchEvent(new Event('change', { bubbles: true }))
    }

    // Walk the visible options, wrapping at both ends: every list here is short enough that walking off
    // one end and expecting the other is the natural gesture, and it matches the dashboard's month grid.
    function step(delta) {
        const shown = visible()
        if (shown.length === 0) { return }
        const position = shown.indexOf(list.querySelector('.combo-option-active'))
        setActive(shown[(position + delta + shown.length) % shown.length])
    }

    // Type-ahead for a row with no filter box, exactly as a native <select> does it: letters jump to the
    // first option starting with what was typed, and the buffer clears after a pause so a new word starts
    // a new search. This is selection, not filtering — nothing is hidden, and no row grows a search box
    // it was not given.
    function typeAhead(key) {
        clearTimeout(typedTimer)
        typedTimer = setTimeout(function () { typed = '' }, 600)
        typed += comboKey(key)
        const match = options.find(function (o) { return keyOf(o).startsWith(typed) })
        if (match) { setActive(match) }
    }

    button.addEventListener('click', function () {
        if (isOpen()) { close(false) } else { open() }
    })

    // Either arrow opens the list from the keyboard, as a native <select> does.
    button.addEventListener('keydown', function (e) {
        if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault()
            open()
        }
    })

    if (search) { search.addEventListener('input', filter) }

    keyHost.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
            // A bare <input> in a form submits on Enter; here it commits the highlighted option instead.
            e.preventDefault()
            choose(list.querySelector('.combo-option-active'))
            return
        }
        if (e.key === 'Escape') {
            e.preventDefault()
            close(true)
            return
        }
        if (e.key === 'Tab') {
            close(false)
            return
        }
        if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault()
            step(e.key === 'ArrowDown' ? 1 : -1)
            return
        }
        // A single printable character, with no modifier: the filter box wants it as text (its own `input`
        // handler runs), a plain listbox uses it to jump.
        if (!search && e.key.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
            e.preventDefault()
            typeAhead(e.key)
        }
    })

    // Delegated, so the handler survives any future re-render of the list and costs one listener.
    list.addEventListener('click', function (e) {
        const option = e.target.closest('.combo-option')
        if (option) { choose(option) }
    })

    document.addEventListener('click', function (e) {
        if (!e.target.closest(`#${id}-picker`)) { close(false) }
    })

    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape') { close(true) }
    })
}

// Every combo-field on the page must be named here - the control is inert until it is, with no error to say so.
wireCombo('timezone')
wireCombo('language')
wireCombo('weekStart')
wireCombo('actionOrder')

// Unlike theme/font above, the language picker can't be applied live: `<html lang>`/`dir` and
// every locale-formatted date/number on the page (including this one) are resolved server-side at
// render time, not by anything this fire-and-forget PATCH returns. Reload once the new value is
// saved, so the effect is visible without a manual navigation.
//
// Guarded explicitly against a NO-OP save (a PATCH that didn't move the value) rather than relying on
// the picker above never sending one: anything that sets `.value` and dispatches the event
// programmatically — as automated UI testing does — reaches htmx directly, without passing through
// the picker's own re-pick guard. Tracking the last value here makes the "only on an actual change"
// rule hold for every input method.
const languageField = document.getElementById('language')
let lastLanguage = languageField.value
languageField.addEventListener('htmx:afterRequest', function (e) {
    if (e.detail.successful && languageField.value !== lastLanguage) {
        window.location.reload()
        return
    }
    lastLanguage = languageField.value
})

// ── Note colour: revert to the built-in default ──────────────────────────
// The picker itself auto-saves (hx-trigger="change"), and the randomise button beside it is the
// shared handler in app.js — so this only has to write the value in and fire the same `change`
// event a hand-picked colour would, which htmx then turns into the identical PATCH. The default
// hex is read off the button's data attribute rather than repeated here: the server renders it
// from UserSettings.DEFAULT_NOTE_COLOUR, which stays the one place it is written down.
//
// The button is inert while the colour ALREADY is the default, so it can never send a no-op save
// (the same rule the note box's Save follows). Kept in step by listening for `change` on the
// input, which covers every path that sets it — the picker, the randomise button and this button.
const noteColourInput = document.getElementById('noteColour')
const noteColourDefaultBtn = document.getElementById('note-colour-default')

function syncNoteColourDefaultBtn() {
    noteColourDefaultBtn.disabled = noteColourInput.value.toLowerCase() === noteColourDefaultBtn.dataset.colourDefault
}

noteColourDefaultBtn.addEventListener('click', function () {
    noteColourInput.value = noteColourDefaultBtn.dataset.colourDefault
    noteColourInput.dispatchEvent(new Event('change', {bubbles: true}))
})
noteColourInput.addEventListener('change', syncNoteColourDefaultBtn)
syncNoteColourDefaultBtn()

// Full-size preview overlay for the Theme / Calendar-style tiles. It is a per-setting
// gallery: opening any tile's (!) lets you step (prev/next) through the OTHER options of
// the SAME picker only — the tiles are scoped by their shared data-preview-group.
let previewTiles = []     // the gallery currently on screen (one picker's tiles)
let previewIndex = 0     // which tile of that gallery is showing
let previewModalImgs = [] // one <img> per tile, created at open time; toggled by display
const EASE = 'cubic-bezier(0.65, 0, 0.35, 1)' // even ease-in-out used by the expand/collapse

// Cancel every animation on the modal/panel so each open or close starts from a clean
// slate AND, crucially, no `fill: forwards` animation is left attached at rest — a
// lingering one keeps the panel on a GPU layer, which makes the icon buttons inside it
// sub-pixel-snap the first time they're hovered.
function clearPreviewAnims() {
    document.getElementById('preview-modal').getAnimations().forEach(function (a) { a.cancel() })
    document.getElementById('preview-modal-panel').getAnimations().forEach(function (a) { a.cancel() })
}

// Returns the URL of the FULL-SIZE image for a preview tile — `data-full` on the tile's <img>
// (see partials/preview-thumb.html), a different file from the small one the tile itself paints.
// Falls back to the tile image so a preview still opens if `data-full` is ever missing.
// Always normalises to an absolute URL for reliable comparison and src assignment.
function previewSrcFor(tile) {
    function toAbs(raw) { return raw ? new URL(raw, document.baseURI).href : '' }
    function srcOf(el) { return toAbs(el.dataset.full || el.currentSrc || el.src || el.dataset.src || '') }
    const imgs = tile.querySelectorAll('img')
    for (let i = 0; i < imgs.length; i++) {
        const el = imgs[i]
        const visible = el.checkVisibility
            ? el.checkVisibility({ visibilityProperty: true, opacityProperty: true })
            : (el.offsetParent !== null && getComputedStyle(el).visibility !== 'hidden')
        if (visible) {return srcOf(el)}
    }
    return imgs.length ? srcOf(imgs[0]) : ''
}

// Every <img> the lightbox has ever built, keyed by its URL, kept in #preview-modal-imgs for the life
// of the page. Closing the modal HIDES them rather than discarding them, so re-opening a picker — or
// opening a second picker and coming back — re-uses the same elements and issues no request at all.
// The files are also content-hashed and served `immutable`, but that only makes a re-fetch cheap;
// keeping the elements is what stops one happening, including when the HTTP cache has evicted them,
// and it skips the re-decode too. Keyed by URL because one file can back tiles in two pickers
// (page-nova-full-dark is both the Theme-dark and the Font-nova preview), which must share one <img>.
const previewImgCache = new Map()

// The modal <img> for a tile, created on first use and re-used forever after.
function previewImgFor(tile, imgClass) {
    const src = previewSrcFor(tile)
    let img = previewImgCache.get(src)
    if (!img) {
        img = document.createElement('img')
        img.src = src
        img.className = imgClass
        img.style.display = 'none'
        if (img.decode) {img.decode().catch(function () {})}
        document.getElementById('preview-modal-imgs').appendChild(img)
        previewImgCache.set(src, img)
    }
    img.alt = tile.dataset.previewTitle // a shared image is titled for the picker it is shown under
    return img
}

// Toggle which pre-loaded modal <img> is visible without mutating any src. Every cached image is
// hidden first, not just this picker's: the container also holds the ones built for other pickers.
function renderPreview() {
    previewImgCache.forEach(function (img) { img.style.display = 'none' })
    if (previewModalImgs[previewIndex]) {previewModalImgs[previewIndex].style.display = ''}
    document.getElementById('preview-modal-title').textContent = previewTiles[previewIndex].dataset.previewTitle
    const multi = previewTiles.length > 1
    document.getElementById('preview-prev').classList.toggle('hidden', !multi)
    document.getElementById('preview-next').classList.toggle('hidden', !multi)
}

window.openPreview = function (btn) {
    const tile = btn.closest('[data-preview-group]')
    const group = tile.dataset.previewGroup
    previewTiles = Array.prototype.slice.call(
        document.querySelectorAll(`[data-preview-group="${  group  }"]`))
    previewIndex = previewTiles.indexOf(tile)
    // One <img> per gallery tile, loaded exactly once for the life of the page (previewImgFor).
    // Subsequent previewStep calls toggle display rather than mutating src, and closing keeps the
    // elements, so neither stepping between tiles nor re-opening a picker ever re-requests an image.
    // Covers all three pickers (theme / calendar / font) through a single code path.
    const imgClass = document.getElementById('preview-modal-imgs').dataset.imgClass
    previewModalImgs = previewTiles.map(function (t) { return previewImgFor(t, imgClass) })
    renderPreview()

    const modal = document.getElementById('preview-modal')
    const panel = document.getElementById('preview-modal-panel')
    // `.modal-overlay` owns `display` in both states (flex when shown, none via the `.hidden`
    // re-assertion), so toggling `.hidden` is the whole show/hide — no `flex` utility to add.
    modal.classList.remove('hidden')
    // Drive the expand with the Web Animations API rather than CSS transitions: WAAPI
    // runs on the compositor and doesn't depend on the browser painting a collapsed
    // start frame first, so there's no pop/stutter. ease-in-out grows evenly from 0.
    clearPreviewAnims()
    const fade = modal.animate([{ opacity: 0 }, { opacity: 1 }],
        { duration: 350, easing: 'ease-out', fill: 'forwards' })
    // Promote opacity to the base style and drop the animation so the backdrop isn't
    // left composited (the class makes the resting state, then cancel releases the layer).
    fade.onfinish = function () { modal.classList.remove('opacity-0'); fade.cancel() }
    const grow = panel.animate([{ transform: 'scale(0)' }, { transform: 'scale(1)' }],
        { duration: 650, easing: EASE, fill: 'forwards' })
    // scale(1) == no transform, so cancelling on finish is visually identical but releases
    // the GPU layer — without this the buttons inside sub-pixel-snap on first hover.
    grow.onfinish = function () { grow.cancel() }
}

// Select the currently-previewed option (same as ticking its radio) and close.
window.applyPreview = function () {
    const radio = previewTiles[previewIndex].querySelector('input[type="radio"]')
    if (radio && !radio.checked) {
        radio.checked = true
        // Bubbles to the radiogroup's hx-patch (which saves it) and the theme listener (which applies it).
        radio.dispatchEvent(new Event('change', { bubbles: true }))
    }
    window.closePreview()
}

window.previewStep = function (delta) {
    if (previewTiles.length < 2) {return}
    previewIndex = (previewIndex + delta + previewTiles.length) % previewTiles.length
    renderPreview()
}

window.closePreview = function () {
    const modal = document.getElementById('preview-modal')
    const panel = document.getElementById('preview-modal-panel')
    if (modal.classList.contains('hidden')) {return}
    clearPreviewAnims()
    // Exact time-reverse of open: the panel zooms out over the full 650ms while the
    // backdrop stays up, and the fade only runs in the LAST 350ms (delay 300ms). Open
    // fades IN first then zooms; reversed, close zooms out then fades — so you actually
    // see the collapse instead of a fast fade hiding it.
    modal.animate([{ opacity: 1 }, { opacity: 0 }],
        { duration: 350, delay: 300, easing: 'ease-in', fill: 'forwards' })
    const shrink = panel.animate([{ transform: 'scale(1)' }, { transform: 'scale(0)' }],
        { duration: 650, easing: EASE, fill: 'forwards' })
    shrink.onfinish = function () {
        modal.classList.add('hidden')
        modal.classList.add('opacity-0') // restore the resting hidden-opacity for next open
        clearPreviewAnims()               // drop the forwards-fills so nothing stays composited
        // The <img> elements are deliberately NOT discarded here (see previewImgCache) — they are
        // simply hidden, so re-opening this picker costs no request. They sit inside the hidden
        // modal, and a display:none image lets the browser drop its decoded bitmap anyway, so what
        // is retained is the element, not the pixels.
        previewImgCache.forEach(function (img) { img.style.display = 'none' })
        previewModalImgs = []
    }
}

document.querySelectorAll('.preview-info').forEach(function (btn) {
    btn.addEventListener('click', function () { window.openPreview(btn) })
})
document.getElementById('preview-modal').addEventListener('click', window.closePreview)
document.getElementById('preview-modal-panel').addEventListener('click', function (e) { e.stopPropagation() })
document.getElementById('preview-apply').addEventListener('click', window.applyPreview)
document.getElementById('preview-close').addEventListener('click', window.closePreview)
document.getElementById('preview-prev').addEventListener('click', function () { window.previewStep(-1) })
document.getElementById('preview-next').addEventListener('click', function () { window.previewStep(1) })

document.addEventListener('keydown', function (e) {
    if (document.getElementById('preview-modal').classList.contains('hidden')) {return}
    if (e.key === 'Escape') {window.closePreview()}
    else if (e.key === 'ArrowLeft') {window.previewStep(-1)}
    else if (e.key === 'ArrowRight') {window.previewStep(1)}
})

// Numeric preference control (Items-per-page, Decimal places): preset pills (coarse,
// one-click) and — where the presets do not span the whole range — a −/+ stepper (fine, ±1),
// both driving one number field. Every interaction saves instantly via the field's custom
// `save` event — no blur-to-commit, no Save button.
//
// The pills and ± stepper are bounded controls: they can only ever produce a value in
// [min, max], so they always succeed. Direct typing, however, can be invalid (out of range
// or non-numeric): that raw value is sent as-is and the server REJECTS it (422). On
// rejection the field is reverted to the last accepted value and the card shows the error in
// red (the shared prefs handler above); it is never silently coerced.
//
// Decimal places has no stepper (its pills are the whole range), so `minus`/`plus` resolve to
// null there and the stepper wiring is skipped; its hidden field cannot be typed into either,
// leaving the pills as the only input.
//
// Two optional shapes serve the per-section page sizes: a `data-num-pref-clear` pill in the
// preset strip CLEARS the field (an empty value is what tells the server that section follows
// the general preference, so the ± then steps from the inherited number the field shows as its
// placeholder), and `saveOn` moves the htmx save onto another element — those rows hang their
// hx-patch on the panel, so one PATCH carries every row rather than one row at a time.
function wireNumericPref(opts) {
    const field   = document.getElementById(opts.field)
    const minus   = document.getElementById(opts.minus)
    const plus    = document.getElementById(opts.plus)
    const presets = document.getElementById(opts.presets)
    const saveOn  = opts.saveOn ? document.getElementById(opts.saveOn) : field
    const clearPill = presets.querySelector('[data-num-pref-clear]')
    const MIN = opts.min
    const MAX = opts.max
    // The field DISPLAYS this language's own digit glyphs (server-rendered `value`/`placeholder` are
    // always plain Latin, since Java can't know the client's resolved language) but every READ below
    // goes through `trueValue`/`shown`, which delocalize first - so `field.value` itself is the only
    // thing that needs converting once, right here, before anything reads or compares it. The actual
    // PATCH is delocalized separately, right before it leaves the browser (see the shared
    // htmx:configRequest listener below) - `field.value` staying localized the whole time is what
    // lets it keep being the visible input text.
    field.value = window.Diurnal.localizeDigits(field.value)
    if (field.placeholder) { field.placeholder = window.Diurnal.localizeDigits(field.placeholder) }
    // The last value the server accepted — the value to restore if a typed entry is rejected.
    let lastGood = field.value

    function clamp(n) {
        if (isNaN(n) || n < MIN) { return MIN }
        if (n > MAX) { return MAX }
        return n
    }

    function mark(pill, active) {
        pill.classList.toggle('num-pref-pill-active', active)
        pill.setAttribute('aria-pressed', active ? 'true' : 'false')
    }

    // Highlight the preset pill matching the current value (none, if it is a custom value), or
    // the "Default" pill when the field is empty. Pills' `data-value` is always plain Latin (it never
    // touches the DOM as visible text there — see partials/num-pref-row.html), so only `field.value`
    // needs delocalizing before the comparison.
    function syncPills() {
        const val = parseInt(window.Diurnal.delocalizeDigits(field.value), 10)
        presets.querySelectorAll('.num-pref-pill').forEach(function (pill) {
            mark(pill, parseInt(pill.dataset.value, 10) === val)
        })
        if (clearPill) { mark(clearPill, field.value === '') }
    }

    // Shows a new value (a plain Latin string) and saves it. A value equal to the one already shown
    // (e.g. pressing − at the minimum, or a pill for the already-selected value) is a no-op — skip
    // the save so we don't PATCH an unchanged setting. Compares against the LOCALIZED form of `next`,
    // since that's what `field.value` itself holds.
    //
    // A number equal to the inherited one is deliberately NOT folded back to the empty "Default"
    // state: setting a row to 25 while the general preference happens to be 25 is an explicit
    // choice to page THAT list by 25, and it must survive the general preference moving to
    // something else. Only the "Default" pill clears a row.
    function commit(next) {
        const shownNext = window.Diurnal.localizeDigits(next)
        if (shownNext === field.value) { return }
        field.value = shownNext
        syncPills()
        htmx.trigger(saveOn, 'save')
    }

    // Bounded controls (pills, ±): the value is clamped into range, so it always validates.
    function setValid(n) {
        commit(String(clamp(n)))
    }

    // ± steps from the shown value, or — for a cleared field — from the inherited value it is
    // showing as its placeholder, so the first press lands next to what the user sees. Both are
    // delocalized first, since either may hold this language's own digit glyphs.
    function shown() {
        return parseInt(window.Diurnal.delocalizeDigits(field.value === '' ? field.placeholder : field.value), 10)
    }

    if (minus) { minus.addEventListener('click', function () { setValid(shown() - 1) }) }
    if (plus)  { plus.addEventListener('click',  function () { setValid(shown() + 1) }) }
    presets.addEventListener('click', function (e) {
        const pill = e.target.closest('.num-pref-pill')
        if (!pill) { return }
        if (pill.hasAttribute('data-num-pref-clear')) {
            commit('')
        } else {
            setValid(parseInt(pill.dataset.value, 10))
        }
    })
    // Direct typing / native arrow keys: send the RAW value (no clamping) so the server validates
    // it. Re-rendered through delocalize→localize first, so whatever the user typed — this
    // language's own digits, plain Latin ones (many keyboards still produce these even under an
    // Arabic layout), or a mix — settles on one consistent, this-language display. The `save` event
    // (not `change`) carries the PATCH, so this handler is not re-entered by the save itself.
    field.addEventListener('change', function () {
        field.value = window.Diurnal.localizeDigits(window.Diurnal.delocalizeDigits(field.value))
        syncPills()
        htmx.trigger(saveOn, 'save')
    })
    // Save result: remember an accepted value, or revert to the last accepted one on
    // rejection (the red error message is shown by the shared prefs handler above). Rows that
    // share a `saveOn` element each handle the one response, restoring their own field.
    saveOn.addEventListener('htmx:afterRequest', function (e) {
        if (e.detail.successful) {
            lastGood = field.value
        } else {
            field.value = lastGood
        }
        syncPills()
    })

    syncPills()
}

// The three numeric-pref field NAMES wireNumericPref manages (pageSize, decimalPlaces, and the
// per-section pageSizeValue - repeated once per row, so htmx collects it as an array). Their
// `<input>`s display this language's own digit glyphs (see wireNumericPref above), but a PATCH is
// built straight from each field's live DOM value - so intercept the outgoing parameters here and
// delocalize any of these three before the request leaves the browser. The server only ever sees
// plain Latin digits, matching every other numeric field in the app. A no-op under a Latin-digit
// language, and harmless for a request that carries none of these names.
document.body.addEventListener('htmx:configRequest', function (e) {
    ['pageSize', 'decimalPlaces', 'pageSizeValue'].forEach(function (name) {
        // e.detail.parameters is htmx's FormData-backed Proxy, not a plain object: reading a
        // MULTI-valued key (pageSizeValue, once per section row) returns its OWN array-flavoured
        // Proxy, not a real Array - `Array.isArray()` passes on it (Array.isArray sees through a
        // Proxy to its target), but its wrapped `.map()` doesn't return the mapped array; it applies
        // the call and re-syncs the underlying FormData itself, so `.map()` evaluates to `undefined`.
        // Assigning THAT back (`parameters[name] = undefined`) hits the proxy's `set` trap, which
        // deletes every existing entry for the key first and then appends the literal string
        // "undefined" once - wiping all N section values down to one corrupt one. Going through the
        // real FormData methods directly (getAll/delete/append, forwarded as-is by the proxy) instead
        // sidesteps that broken wrapper entirely and works identically for a single-valued key
        // (pageSize, decimalPlaces) and a multi-valued one (pageSizeValue).
        const values = e.detail.parameters.getAll(name)
        if (values.length === 0) { return }
        e.detail.parameters.delete(name)
        values.forEach(function (v) { e.detail.parameters.append(name, window.Diurnal.delocalizeDigits(v)) })
    })
})

// Per-section page sizes: the same control as the row above, plus the "Default" pill, saving
// through the panel so one PATCH carries the whole set (the endpoint replaces every override
// with what it is sent, so a row must never save on its own).
const pageSizeFields = document.querySelectorAll('[data-page-size-section]')

// wireNumericPref (above) now reads window.Diurnal.localizeDigits/delocalizeDigits at CALL time
// (its very first lines), not just from listener callbacks that fire later — so, unlike the rest of
// this file, these three calls can't run at plain top level: despite this file's own header comment
// ("after the shared /js/app.js"), settings.js is actually the LAST thing inside layout.html's
// `{#insert body}` and app.js is the NEXT script tag after that whole insertion closes — meaning
// app.js provably runs AFTER settings.js reaches this point, not before, and window.Diurnal.
// localizeDigits does not exist yet. DOMContentLoaded fires only once every parser-blocking
// <script> in the document — including that later app.js — has finished executing, so deferring
// these three calls to it is what actually gets the documented order. See the load-order note this
// forced onto the top of the file.
document.addEventListener('DOMContentLoaded', function () {
    wireNumericPref({ field: 'pageSize', minus: 'pageSizeMinus', plus: 'pageSizePlus',
                      presets: 'pageSizePresets', min: 1, max: 100 })
    wireNumericPref({ field: 'decimalPlaces', presets: 'decimalPlacesPresets', min: 0, max: 2 })
    pageSizeFields.forEach(function (field) {
        wireNumericPref({ field: field.id, minus: `${field.id}-minus`, plus: `${field.id}-plus`,
                          presets: `${field.id}-presets`, min: 1, max: 100, saveOn: 'page-size-sections-panel' })
    })
})

// The general "Items per page" is what a section without its own value falls back to, and every
// such row shows it as a placeholder — so re-label them all when it changes, rather than leaving
// a stale number on screen (and under the ± steppers) until the next page load.
const generalPageSize = document.getElementById('pageSize')
generalPageSize.addEventListener('htmx:afterRequest', function (e) {
    if (!e.detail.successful) { return }
    pageSizeFields.forEach(function (field) { field.placeholder = generalPageSize.value })
})

// The overrides disclosure: collapsed on load, since most users want one value everywhere.
const pageSizeToggle = document.getElementById('page-size-sections-toggle')
const pageSizePanel = document.getElementById('page-size-sections-panel')
pageSizeToggle.addEventListener('click', function () {
    const opening = pageSizePanel.classList.contains('hidden')
    pageSizePanel.classList.toggle('hidden', !opening)
    pageSizeToggle.setAttribute('aria-expanded', String(opening))
})

// Assign src from data-src for all preview thumbnails so fetches are deferred until
// after the page renders. decode() is called so the lightbox open is flash-free.
document.querySelectorAll('#prefs-form .preview-img').forEach(function (el) {
    if (el.dataset.src) {el.src = el.dataset.src}
    if (el.decode) {el.decode().catch(function () {})}
});

// ── Action stats: reorder (handle) + toggle (short press) + rename (button) + tooltip (hover / long press) ──
// One handler owns the whole list, so the four gestures never collide:
//   • Reorder — a drag that STARTS on the handle (Pointer Events, so it works with mouse AND
//     touch; the native HTML5 drag-and-drop API never fires on touch). Releasing after a move
//     dispatches the custom `reorder` event that drives the list's htmx PATCH.
//   • Toggle — a SHORT press anywhere on a row EXCEPT the handle flips that row's (visual-only,
//     pointer-events-none) checkbox and dispatches a `change`, so the same PATCH fires. The
//     shared #prefs-form handler flashes "Saved". Because the PATCH sends every row's hidden
//     `statsOrder`, disabling a stat keeps its position; only reordering changes it.
//   • Rename — the hover/focus-revealed Rename button swaps the caption for an input holding the
//     row's CUSTOM name (blank = the built-in one, which is the input's placeholder). Committing
//     copies it into the row's hidden `statsLabel` and dispatches a `change` there, so a rename
//     saves through the very same PATCH; emptying the field restores the built-in name. Nothing in
//     the editor toggles or reorders the row, and while the editor is OPEN the row's two OTHER
//     gestures are frozen until the rename is saved or cancelled: a click anywhere on it (or space on
//     its checkbox) no longer toggles it, and a drag from its handle no longer reorders it — so a
//     press meant for the editor cannot flip or move the stat. Both are shown as frozen: the checkbox
//     and the handle fade (see .settings-field-edit in app.css).
//   • Tooltip — the description shows on hover (desktop, pure CSS via `group-hover`) or on a
//     LONG press of the text (touch, adding `.tip-open`). A long press opens the tooltip WITHOUT
//     toggling or reordering.
// Shared `suppressClick` guarantees a completed drag or a long-press never becomes a toggle.
(function () {
    const list = document.getElementById('stats-fields-list')
    if (!list) {return}

    const LONG_PRESS_MS = 500
    let dragged = null        // row being reordered (drag started on its handle)
    let moved = false         // whether that drag actually moved a row
    let dragOrigin = 0        // pointer y the dragged row's slot corresponds to (rebased on every re-slot)
    let tipTimer = null       // pending long-press-to-open-tooltip timer
    let suppressClick = false // set by a drag or a long-press so the next click won't toggle

    // The sibling the dragged row should sit BEFORE for a pointer at height y — the first
    // row whose vertical midpoint is below y. null → past the last row (append).
    // Measured in LAYOUT coordinates (offsetTop), not from the viewport rect: a row that is
    // mid-slide carries a transform, and hit-testing against that animated position would keep
    // flipping it back and forth as it travels. offsetTop ignores transforms; the list and its
    // rows share an offsetParent, so the pointer only needs that parent's viewport offset.
    function referenceRow(y) {
        const layoutY = y - (list.getBoundingClientRect().top - list.offsetTop)
        const rows = list.querySelectorAll('.stats-field-row')
        for (let i = 0; i < rows.length; i++) {
            if (rows[i] === dragged) {continue}
            if (layoutY < rows[i].offsetTop + rows[i].offsetHeight / 2) {return rows[i]}
        }
        return null
    }

    // Move the dragged row into a new slot, sliding every row it displaces from where it WAS to
    // where it now is: the DOM move is instant, so each displaced row is given the inverse offset
    // as a transform with transitions off, then released so the `.stats-field-row` transform
    // transition carries it into its new slot. Without this a displaced row simply appears there.
    // The dragged row itself is NOT animated — it stays under the pointer (see dragTo), so its own
    // slot change is cancelled out by rebasing `dragOrigin` by however far the slot moved.
    function slideInto(before) {
        if (before === dragged.nextElementSibling) {return}   // already in that slot: nothing moves
        const rows = Array.from(list.querySelectorAll('.stats-field-row'))
        const previousTops = new Map()
        rows.forEach(function (row) { previousTops.set(row, row.getBoundingClientRect().top) })
        const draggedSlot = dragged.offsetTop                 // layout, so the drag transform is excluded
        list.insertBefore(dragged, before)
        dragOrigin += dragged.offsetTop - draggedSlot
        rows.forEach(function (row) {
            if (row === dragged) {return}
            row.style.transition = 'none'
            row.style.transform = ''   // drop any in-flight offset, so the new slot is measured, not it
            const delta = previousTops.get(row) - row.getBoundingClientRect().top
            if (delta === 0) { row.style.transition = ''; return }
            row.style.transform = `translateY(${delta}px)`
            void row.offsetWidth       // commit that start state before transitions come back on
            row.style.transition = ''
            row.style.transform = ''
        })
    }

    // Hold the dragged row under the pointer: it is offset from its own slot by however far the
    // pointer has travelled since that slot was established. `.stats-field-dragging` turns the row's
    // transform transition off (it must not lag the finger) and lifts it over its neighbours.
    function dragTo(y) {
        dragged.style.transform = `translateY(${y - dragOrigin}px)`
    }

    function closeTips() {
        list.querySelectorAll('.stats-field-label.tip-open').forEach(function (el) {
            el.classList.remove('tip-open')
        })
    }

    // ── Rename: the hidden statsLabel input is the stored value, the text input only its editor ──
    // The read and edit elements are SIBLINGS in one row (caption ↔ input, Rename ↔ Save+Cancel), each
    // pair sharing a slot, so flipping a row is just swapping which of each pair is hidden — nothing
    // re-flows and no text moves (the caption carries the input's box metrics; see app.css).
    function storedLabelOf(row) { return row.querySelector('input[name="statsLabel"]') }
    function inputOf(row) { return row.querySelector('.stats-field-input') }

    function setEditing(row, editing) {
        row.querySelector('.stats-field-label').classList.toggle('hidden', editing)
        inputOf(row).classList.toggle('hidden', !editing)
        row.querySelector('.stats-field-rename-btn').classList.toggle('hidden', editing)
        row.querySelector('.stats-field-save-btn').classList.toggle('hidden', !editing)
        row.querySelector('.stats-field-cancel-btn').classList.toggle('hidden', !editing)
        row.classList.toggle('settings-field-edit', editing)
    }

    function isEditing(row) { return !inputOf(row).classList.contains('hidden') }

    function closeEditor(row) { setEditing(row, false) }

    function closeEditors() {
        list.querySelectorAll('.stats-field-row').forEach(function (row) {
            if (isEditing(row)) {closeEditor(row)}
        })
    }

    // Only one row edits at a time, and the editor always opens on the stat's CURRENT caption — its
    // custom name if it has one, otherwise the built-in name — so editing always starts from what the
    // user can see rather than from a blank field for the un-renamed rows.
    function openEditor(row) {
        closeEditors()
        const input = inputOf(row)
        input.value = row.querySelector('.stats-field-caption').textContent.trim()
        setEditing(row, true)
        input.focus()
        input.select()
    }

    function commitEditor(row) {
        const stored = storedLabelOf(row)
        const input = inputOf(row)
        const typed = input.value.trim()
        // Emptying the field and typing the built-in name (the placeholder) mean the same thing: not
        // renamed. The editor pre-fills with the current caption, so saving an un-renamed row untouched
        // lands here — storing that would pin the stat's wording against future re-labelling. The server
        // applies the same rule (StatField.encode), so this only keeps the UI from a pointless save.
        const custom = typed === '' || typed === input.placeholder ? '' : typed
        closeEditor(row)
        if (custom === stored.value) {return}   // nothing actually changed: no request
        stored.value = custom
        row.querySelector('.stats-field-caption').textContent = custom === '' ? input.placeholder : custom
        stored.dispatchEvent(new Event('change', { bubbles: true }))
    }

    list.addEventListener('pointerdown', function (e) {
        // A press on an open editor is text editing: never a drag, a toggle or a tooltip.
        if (e.target.closest('.stats-field-input')) {return}
        suppressClick = false
        const handle = e.target.closest('.stats-field-handle')
        if (handle) {
            const row = handle.closest('.stats-field-row')
            if (!row) {return}
            // Frozen while renamed: no reorder either (see the click handler). preventDefault keeps the
            // press from reaching the compatibility mousedown, so the caret stays in the editor and its
            // Save/Cancel (revealed by `:focus-within`) do not vanish under a press that did nothing.
            if (isEditing(row)) { e.preventDefault(); return }
            e.preventDefault()
            dragged = row
            moved = false
            dragOrigin = e.clientY
            row.classList.add('opacity-50', 'stats-field-dragging')
            // Capture so pointermove/up keep firing even if the pointer leaves the handle.
            handle.setPointerCapture(e.pointerId)
            return
        }
        // Otherwise arm a long-press on the text → its description tooltip.
        const label = e.target.closest('.stats-field-label')
        if (!label) {return}
        tipTimer = setTimeout(function () {
            tipTimer = null
            suppressClick = true   // this press is a long-press: swallow the toggle click
            closeTips()
            label.classList.add('tip-open')
        }, LONG_PRESS_MS)
    })

    list.addEventListener('pointermove', function (e) {
        if (dragged) {
            e.preventDefault()
            moved = true
            slideInto(referenceRow(e.clientY))
            dragTo(e.clientY)
            return
        }
        // Any movement means a scroll/drag, not a long press.
        if (tipTimer) { clearTimeout(tipTimer); tipTimer = null }
    })

    function endPress() {
        if (dragged) {
            // Dropping restores the transform transition first, so a row released between slots
            // eases the last few pixels into the one it landed in rather than snapping there.
            dragged.classList.remove('opacity-50', 'stats-field-dragging')
            dragged.style.transform = ''
            dragged = null
            if (moved) {
                suppressClick = true   // a completed drag must not also toggle
                list.dispatchEvent(new CustomEvent('reorder', { bubbles: true }))
            }
            return
        }
        if (tipTimer) { clearTimeout(tipTimer); tipTimer = null }
    }
    list.addEventListener('pointerup', endPress)
    list.addEventListener('pointercancel', endPress)

    // A scroll is never a long press. `pointermove` above already disarms the timer when the FINGER
    // moves, but a touch that rests on a row while the page scrolls under it (a flick handed over to
    // momentum, a scroll started elsewhere, a browser that stops reporting moves once it takes the
    // gesture over as a scroll) leaves the timer running and pops the description open mid-scroll.
    // Cancel on the scroll itself, and dismiss anything already open. Capture, because the scroll
    // event does not bubble from a scrolling ancestor; passive, because nothing here is prevented.
    window.addEventListener('scroll', function () {
        if (tipTimer) { clearTimeout(tipTimer); tipTimer = null }
        closeTips()
    }, { capture: true, passive: true })

    list.addEventListener('click', function (e) {
        // The rename controls are checked BEFORE the keyboard guard below, so they work with Enter/space too.
        const renameBtn = e.target.closest('.stats-field-rename-btn')
        if (renameBtn) { openEditor(renameBtn.closest('.stats-field-row')); return }
        const saveBtn = e.target.closest('.stats-field-save-btn')
        if (saveBtn) { commitEditor(saveBtn.closest('.stats-field-row')); return }
        const cancelBtn = e.target.closest('.stats-field-cancel-btn')
        if (cancelBtn) { closeEditor(cancelBtn.closest('.stats-field-row')); return }
        if (e.target.closest('.stats-field-input')) {return} // clicking in the editor never toggles the row
        const row = e.target.closest('.stats-field-row')
        if (!row) {return}
        // A row being renamed is frozen shown/hidden until the edit is saved or cancelled: the whole row is
        // a toggle target, so a click aimed at the editor that lands a pixel outside it would otherwise flip
        // the stat mid-rename (and PATCH it). preventDefault covers the keyboard case, where the click comes
        // from space on the focused checkbox and would toggle it natively.
        if (isEditing(row)) { e.preventDefault(); return }
        if (e.detail === 0) {return}                       // keyboard (space) → native toggle
        if (e.target.closest('.stats-field-handle')) {return}
        if (suppressClick) { suppressClick = false; return }
        const checkbox = row.querySelector('input[type="checkbox"]')
        if (!checkbox || checkbox.disabled) {return}      // mandatory ("Always shown")
        checkbox.checked = !checkbox.checked
        checkbox.dispatchEvent(new Event('change', { bubbles: true }))
    })

    // Enter commits a rename, Escape abandons it — the usual in-place-edit keys.
    list.addEventListener('keydown', function (e) {
        if (!e.target.classList.contains('stats-field-input')) {return}
        if (e.key === 'Enter') {
            e.preventDefault()
            commitEditor(e.target.closest('.stats-field-row'))
        } else if (e.key === 'Escape') {
            e.preventDefault()
            closeEditor(e.target.closest('.stats-field-row'))
        }
    })

    // The editor input carries no name (it is not part of the arrangement), but its native change on
    // blur would still reach the list's htmx PATCH and flash "Saved" for an abandoned edit. Captured
    // here so only a committed rename — which fires `change` on the hidden statsLabel — ever saves.
    list.addEventListener('change', function (e) {
        if (e.target.classList.contains('stats-field-input')) {e.stopPropagation()}
    }, true)

    // Stop the native long-press / right-click menu on the text from fighting the tooltip.
    list.addEventListener('contextmenu', function (e) {
        if (e.target.closest('.stats-field-label')) {e.preventDefault()}
    })

    // On touch (no hover-out) a press outside an open tooltip dismisses it.
    document.addEventListener('pointerdown', function (e) {
        if (!e.target.closest('.stats-field-label.tip-open')) {closeTips()}
    })
})()

// ── Identity-provider connection (Settings → Account) ─────────────
// Arm/cancel confirm for Connect, mirroring the logout-all in-place confirm — connecting is a
// one-way conversion (the password is removed), so it must be armed deliberately. The elements
// only render for an unlinked local account with OIDC enabled, so the pair is wired defensively.
const oidcConnectArm = document.getElementById('oidc-connect-arm-btn')
if (oidcConnectArm) {
    oidcConnectArm.addEventListener('click', function () {
        swapField('oidc-connect-view', 'oidc-connect-confirm')
    })
    document.getElementById('oidc-connect-cancel-btn').addEventListener('click', function () {
        swapField('oidc-connect-confirm', 'oidc-connect-view')
    })
}

// ── API key (Settings → Account) ──────────────────────────────────
// Show/hide and copy the key, and arm/cancel the row's two in-place confirms. Delegated from the card, because the row
// replaces itself with every response (see partials/api-key-panel.html). The password fields' reveal wiring is not reused:
// it only runs for an account that has a password, and an OIDC-only one has a key too.
function revealApiKey(revealed) {
    const button = document.querySelector('[data-api-key-reveal]')
    document.getElementById('api-key-value').type = revealed ? 'text' : 'password'
    button.setAttribute('aria-pressed', String(revealed))
    button.querySelector('[data-eye-show]').classList.toggle('hidden', revealed)
    button.querySelector('[data-eye-hide]').classList.toggle('hidden', !revealed)
}

function copyApiKey(copiedMessage) {
    const input = document.getElementById('api-key-value')
    // Shown and selected instead when the browser will not copy: the clipboard only exists over HTTPS (or on localhost),
    // and a plain-HTTP deployment still needs a way to get the key out.
    function selectInstead() {
        revealApiKey(true)
        input.select()
    }
    if (!navigator.clipboard) {
        selectInstead()
        return
    }
    navigator.clipboard.writeText(input.value)
        .then(function () { showAccountStatus(copiedMessage, false) })
        .catch(selectInstead)
}

document.getElementById('settings-account').addEventListener('click', function (e) {
    if (e.target.closest('[data-api-key-reveal]')) {
        revealApiKey(document.getElementById('api-key-value').type === 'password')
        return
    }

    const copy = e.target.closest('[data-api-key-copy]')
    if (copy) {
        copyApiKey(copy.dataset.apiKeyCopy)
        return
    }

    const trigger = e.target.closest('[data-api-key-show]')
    if (!trigger) {return}
    document.querySelectorAll('[data-api-key-state]').forEach(function (state) {
        state.classList.toggle('hidden', state.dataset.apiKeyState !== trigger.dataset.apiKeyShow)
    })
})

// ── Data export options (Settings → Data) ─────────────────────────
// The Export button is a plain link to GET /api/v1/data/export, and the "Export attachments" checkbox beside it
// decides whether that link carries ?attachments=false. Rewriting the href is the whole mechanism.
//
// Not a GET form, which would be the no-script way to do it: an unchecked checkbox is not submitted at all, so a
// form could only ever ADD a parameter - and the API's own default is to include attachments, which is the right
// default for something calling itself a backup. Rewriting the link instead keeps that default and lets the box
// turn it off. With scripting off the link stays exactly as rendered, so the export is complete, which is the
// safe way for this particular control to fail.
//
// The checkbox is only rendered for an account that HAS attachments, so this block is a no-op on most pages.
;(function () {
    const exportLink = document.getElementById('data-export-link')
    const includeAttachments = document.getElementById('data-export-attachments')
    if (!exportLink || !includeAttachments) {return}

    // Captured before anything is appended, so repeated toggling can never stack query strings.
    const baseUrl = exportLink.getAttribute('href') || ''

    function applyExportOptions() {
        exportLink.setAttribute('href', includeAttachments.checked ? baseUrl : `${baseUrl  }?attachments=false`)
    }

    includeAttachments.addEventListener('change', applyExportOptions)
    // Applied once on load too: a browser restoring a form state on a back-navigation can leave the box unchecked
    // while the link still says what the server rendered.
    applyExportOptions()
})()

// ── Data import (Settings → Data) ─────────────────────────────────
// Two steps over ONE upload: the chosen file is posted to /preview, which writes nothing and answers
// the panel describing what would change; the Import button in that panel posts the very same bytes to
// /import, which commits. Nothing is staged on the server between them — re-sending a few kilobytes
// costs less than holding a user's whole journal in memory (in the clear) for as long as a tab is open,
// and it means the commit validates the bytes it is about to write rather than trusting an earlier
// verdict.
//
// Neither htmx nor fetch, but XMLHttpRequest - for two separate reasons, both of which are about this
// being the largest upload in the app:
//   * not htmx, because a refused archive is an expected outcome answered with a 422, and htmx
//     unsuppressably console.errors every 4xx (the login/register/password cards avoid it the same way);
//   * not fetch, because fetch cannot report how much of a request BODY has been sent, which is the whole
//     of the wait for an archive carrying attachments. Same trade, and same answer, as the note box's
//     attachment upload (note.js) - see the progress rail in settings.html.
//
// The body is the File ITSELF, never the ArrayBuffer of it. A Blob body is streamed off disk by the
// browser, where an ArrayBuffer one is copied out of the tab's own heap: measured in Chromium against a
// 40 MB archive over localhost, posting the File took 210 ms and posting its ArrayBuffer took 4,000 ms,
// on top of the read that produced it. A File is also re-readable, so the second post costs nothing to
// prepare - which is what this two-step flow needs of it.
;(function () {
    const fileInput = document.getElementById('data-import-file')
    if (!fileInput) {return}

    // Server-rendered in the viewer's own language (msg:noFileChosen) - captured once, before any
    // selection, so resetting the picker never has to guess the translated text back out of thin air.
    const filenameSpan = document.getElementById('data-import-filename')
    const noFileChosenLabel = filenameSpan ? filenameSpan.textContent : ''

    function resetFilenameLabel() {
        if (filenameSpan) {filenameSpan.textContent = noFileChosenLabel}
    }

    // The upload bound and the two translated refusals, all server-rendered onto the input (see the note
    // beside them in settings.html). A body over the bound is refused by the HTTP layer itself with an
    // EMPTY 413 that never reaches the application, so the size is checked HERE, before anything is sent -
    // otherwise a gigabyte goes up the wire only to be killed mid-body by a limit the app never sees.
    const maxUploadBytes = Number(fileInput.dataset.maxUploadBytes)
    const tooLargeMessage = fileInput.dataset.tooLargeMessage
    const serverBusyMessage = fileInput.dataset.serverBusyMessage

    // The panel is replaced wholesale on every response, so it is looked up per use rather than held.
    function panel() {return document.getElementById('import-panel')}

    // The upload's progress rail. It lives OUTSIDE #import-panel (see settings.html), so unlike the panel
    // these three survive every swap and are held.
    const progressRow = document.getElementById('data-import-progress-row')
    const progress = document.getElementById('data-import-progress')
    const progressBar = document.getElementById('data-import-progress-bar')

    // How full the rail starts: a visible sliver rather than nothing, since a rail at exactly zero reads as
    // a control that has failed to start. Smaller than the note box's 8%, because an archive is the larger
    // upload of the two - the sliver is there to be seen, not to overstate what has actually gone.
    const START_PROGRESS = 0.04

    function showProgress(fraction) {
        if (!progressRow || !progress || !progressBar) {return}
        const percent = Math.max(0, Math.min(100, Math.round(fraction * 100)))
        progressRow.hidden = false
        progress.setAttribute('aria-valuenow', String(percent))
        progressBar.style.width = `${percent  }%`
    }

    function hideProgress() {
        if (!progressRow || !progress || !progressBar) {return}
        progressRow.hidden = true
        progress.setAttribute('aria-valuenow', '0')
        progressBar.style.width = '0'
    }

    // An import that carried settings.csv has just replaced the very preferences this page is rendered FROM -
    // theme and font are html classes, and the language decides every word and date on it - so the card is
    // correct and everything around it is stale. Reloading is the same answer the language picker above already
    // gives for the same reason.
    //
    // The success panel is carried across the reload rather than lost to it: it is the only confirmation the
    // import worked at all, and an import that changed nothing visible would otherwise look like one that did
    // nothing. Only the APPLIED panel is ever stored, and it holds counts alone - never an action name, never a
    // note - so nothing private is put into browser storage (unlike the note draft, which says so at length).
    const RESTORED_PANEL_KEY = 'diurnal.importPanel'

    function reloadIfSettingsRestored() {
        const current = panel()
        if (!current || !current.querySelector('[data-settings-restored]')) {return}
        try { sessionStorage.setItem(RESTORED_PANEL_KEY, current.outerHTML) } catch (e) {}
        window.location.reload()
    }

    function showPanel(html) {
        const current = panel()
        if (!current) {return}
        current.outerHTML = html
        // A raw outerHTML swap, not an htmx one - htmx:afterSwap never fires here, so the digit-
        // localization DOM pass (.js-digits, e.g. the import summary's embedded action/log/note
        // counts) has to be re-run by hand, the same as every other hand-made swap in this
        // codebase (dashboard.js's day panel/stats-summary card, stats.js's chart modal).
        window.Diurnal.localizeDigitsIn(panel())
    }

    function failed(message) {
        showPanel(`<div id="import-panel" class="mt-3">${window.Diurnal.bannerHtml(message)}</div>`)
    }

    // The FILE currently under consideration - the File object itself, never a copy of its bytes. Held only
    // between the preview and the confirmation, and dropped as soon as either finishes. A File can be posted
    // as many times as it is asked for, which is what lets the confirmation re-send exactly what the preview
    // was computed from without a byte of it ever entering this tab's heap.
    let pending = null

    // 200 and 422 are the only two answers whose BODY is a rendered panel - a refused archive is an
    // expected outcome the app words itself (TransferInternalResource). Every other status is answered
    // by something that is not a panel at all, and the HTTP layer's own 413 carries no body whatsoever:
    // swapping that in replaced #import-panel with nothing, silently deleting the element and leaving
    // the card permanently inert with no banner and no way back short of a reload. Anything unexpected
    // therefore becomes a banner instead of a swap.
    //
    // Two of those bodiless answers are worth wording properly rather than leaving to the generic
    // "something went wrong": both are the server declining to READ the upload, and both are things the
    // user can act on - shrink the file, or simply wait. A 429 in particular is temporary, so saying so
    // is the difference between retrying and giving up. Their text is already translated, on the file
    // input (see settings.html).
    const REFUSED = 422
    const TOO_LARGE = 413
    const SERVER_BUSY = 429

    // The wording for a status whose body is not a panel, falling back to the generic banner for one that
    // is genuinely unexpected rather than a bound the app sets for itself.
    function statusMessage(status) {
        if (status === TOO_LARGE) {return tooLargeMessage}
        if (status === SERVER_BUSY) {return serverBusyMessage}
        return window.Diurnal.i18n.somethingWentWrong
    }

    // Resolves once the answer has been dealt with, however it turned out - the caller's follow-up (clearing
    // the picker, reloading a page whose settings were replaced) runs on any outcome, exactly as it did when
    // this was a fetch whose own catch swallowed the failure.
    function post(url) {
        return new Promise(function (resolve) {
            const xhr = new XMLHttpRequest()
            xhr.open('POST', url)
            xhr.setRequestHeader('Content-Type', 'application/zip')
            xhr.setRequestHeader('Accept', 'text/html')
            xhr.responseType = 'text'
            xhr.upload.onprogress = function (ev) {
                if (ev.lengthComputable) {showProgress(ev.loaded / ev.total)}
            }
            // Filled the moment the last byte is SENT, which is honest - what is left after that is the server
            // reading the archive, not the upload. Without it a small archive never animates at all: the whole
            // body goes out in one chunk and onprogress may not fire even once.
            xhr.upload.onload = function () {showProgress(1)}
            xhr.onload = function () {
                hideProgress()
                received(xhr)
                resolve()
            }
            // The body is the File, so a request that ends with no answer at all is the browser failing to send
            // it - the file having been moved, renamed or replaced since it was chosen. That is the failure this
            // flow actually has, and the one the user can act on by choosing it again.
            xhr.onerror = function () {
                hideProgress()
                failed(window.Diurnal.i18n.fileCouldNotBeRead)
                resolve()
            }
            // A visible sliver rather than nothing: a rail at exactly zero reads as a control that has failed to
            // start. Shown before send() so it is on screen for the whole of the wait.
            showProgress(START_PROGRESS)
            xhr.send(pending)
        })
    }

    function received(xhr) {
        if (window.Diurnal.sessionExpiredXhr(xhr)) {
            window.location.assign(window.Diurnal.url('/login'))
            return
        }
        if ((xhr.status >= 200 && xhr.status < 300) || xhr.status === REFUSED) {
            showPanel(xhr.responseText)
            return
        }
        failed(statusMessage(xhr.status))
    }

    fileInput.addEventListener('change', function () {
        const file = fileInput.files && fileInput.files[0]
        if (!file) {
            resetFilenameLabel()
            return
        }
        // The filename itself is the user's own OS-supplied text (like a zone id), never translated -
        // only the surrounding "Choose file"/"No file chosen" chrome is a bundle entry.
        if (filenameSpan) {filenameSpan.textContent = file.name}
        if (maxUploadBytes > 0 && file.size > maxUploadBytes) {
            pending = null
            failed(tooLargeMessage)
            return
        }
        pending = file
        post(window.Diurnal.url('/internal/data/import/preview'))
    })

    // Delegated: the Import/Cancel buttons only exist once a preview has been rendered into the panel.
    document.getElementById('settings-data').addEventListener('click', function (e) {
        if (e.target.id === 'data-import-confirm') {
            if (!pending) {return}
            e.target.disabled = true
            post(window.Diurnal.url('/internal/data/import')).then(function () {
                pending = null
                fileInput.value = ''
                resetFilenameLabel()
                reloadIfSettingsRestored()
            })
        } else if (e.target.id === 'data-import-cancel') {
            pending = null
            fileInput.value = ''
            resetFilenameLabel()
            showPanel('<div id="import-panel" class="mt-3"></div>')
        }
    })

    // Put back the panel the reload above interrupted, and take it out of storage as it goes, so a later manual
    // refresh shows the idle card rather than a stale success banner.
    let restored = null
    try {
        restored = sessionStorage.getItem(RESTORED_PANEL_KEY)
        sessionStorage.removeItem(RESTORED_PANEL_KEY)
    } catch (e) {}
    if (restored) {showPanel(restored)}
})()
