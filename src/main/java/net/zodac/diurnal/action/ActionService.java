/*
 * BSD Zero Clause License
 *
 * Copyright (c) 2026-2026 zodac.net
 *
 * Permission to use, copy, modify, and/or distribute this software for any
 * purpose with or without fee is hereby granted.
 *
 * THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
 * WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
 * MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY
 * SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
 * WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
 * ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF OR
 * IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
 */

package net.zodac.diurnal.action;

import io.quarkus.hibernate.orm.panache.Panache;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityExistsException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.SplittableRandom;
import java.util.UUID;
import net.zodac.diurnal.log.ActionLog;
import net.zodac.diurnal.stats.cache.SubjectStatsCache;
import net.zodac.diurnal.text.TextFields;
import net.zodac.diurnal.text.TextOutcome;
import net.zodac.diurnal.text.TextValidation;
import net.zodac.diurnal.user.User;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;

/**
 * The single owner of every action mutation — create, update, delete — plus the read-only colour suggestion behind the new-action form's randomise
 * control, shared by the web UI's HTMX endpoints ({@link ActionsInternalResource}) and the public API ({@link ActionsApiResource}), so a rule
 * change here applies to both by construction (the {@code AuthenticationService} pattern). Each resource only translates the returned
 * {@link ActionResult} into its medium; validation order is blank → too long → duplicate → colour. A malformed colour is rejected on both surfaces
 * (never silently corrected); an <em>absent</em> colour on creation is filled in with a suggestion ({@link #suggestColour(User)}), the same answer
 * the randomise control would give.
 *
 * <p>
 * The name is validated and normalised by the shared {@link TextValidation} pipeline against {@link TextFields#ACTION_NAME}, so it obeys the same
 * blank/length/content rules as every other free-text input in the app, and what is stored is the cleaned value.
 *
 * <p>
 * Callers own the transaction (each resource method is {@code @Transactional}); this bean only assumes one is active.
 */
@ApplicationScoped
class ActionService {

    private static final Logger LOGGER = LogManager.getLogger(ActionService.class);

    /**
     * Creates a new action for the user.
     *
     * @param user   the acting user
     * @param name   the submitted name ({@code null} is treated as blank)
     * @param colour the submitted colour; {@code null} takes a suggested one, a malformed value is rejected
     * @return the outcome
     */
    ActionResult create(final User user, final @Nullable String name, final @Nullable String colour) {
        final TextOutcome nameOutcome = TextValidation.check(TextFields.ACTION_NAME, name);
        if (!(nameOutcome instanceof TextOutcome.Valid(final String normName))) {
            return nameRejection((TextOutcome.Failure) nameOutcome);
        }
        if (Action.count("userId = ?1 and name = ?2", user.id, normName) > 0L) {
            return new ActionResult.DuplicateName(normName);
        }
        if (colour != null && ActionValidation.isColourInvalid(colour)) {
            return new ActionResult.InvalidColour();
        }

        final Action action = new Action();
        action.userId = user.id;
        action.name = normName;
        // An absent colour on creation gets a suggestion rather than the neutral slate: an action's colour exists to tell its calendar dot from
        // every other one, which a shared grey does not do. The web form shows the same suggestion up front, so this branch is only reached by an
        // API caller that omitted the field.
        action.colour = colour == null ? suggestColour(user) : colour;
        action.persist();

        // The duplicate pre-check above is a TOCTOU: two concurrent creates of the same name can both pass it, and the loser would otherwise
        // surface actions_user_name_unique as a 500 at commit. Flushing here forces the INSERT now, turning that race into the same DuplicateName
        // result. The failed flush marks the (caller-owned) transaction rollback-only, so nothing persists and the in-memory error response is
        // preserved (Quarkus rolls back cleanly rather than committing).
        // Hibernate ORM 8's flush reports the violation wrapped in an EntityExistsException; ORM 7 threw it bare, so both are caught.
        try {
            Panache.getEntityManager().flush();
        } catch (final ConstraintViolationException | EntityExistsException e) {
            LOGGER.debug("Concurrent duplicate action name '{}' for user {}", normName, user.email, e);
            return new ActionResult.DuplicateName(normName);
        }

        LOGGER.info("Action created: {} (colour={}) for user {}", action.id, action.colour, user.email);
        return new ActionResult.Success(action);
    }

    /**
     * Renames and/or recolours an owned action. A {@code null} name or colour keeps the current value (PATCH semantics) — a caller whose contract
     * requires the field (the web form) normalises an absent value to blank first, so it is rejected rather than skipped.
     *
     * @param user   the acting user
     * @param id     the action's id
     * @param name   the new name, or {@code null} to keep the current one
     * @param colour the new colour, or {@code null} to keep the current one; a malformed value is rejected
     * @return the outcome
     */
    ActionResult update(final User user, final UUID id, final @Nullable String name, final @Nullable String colour) {
        final Action action = findOwned(user, id);
        if (action == null) {
            return new ActionResult.NotFound();
        }

        // Every rejection must happen BEFORE the first field is assigned: `action` is a managed entity, so an assignment ahead of a later
        // rejection would still be flushed on commit — a 4xx that silently persisted half the request. null IS the "field absent from the PATCH"
        // state: the current name is kept.
        String normName = null;
        if (name != null) {
            final TextOutcome nameOutcome = TextValidation.check(TextFields.ACTION_NAME, name);
            if (!(nameOutcome instanceof TextOutcome.Valid(final String value))) {
                return nameRejection((TextOutcome.Failure) nameOutcome);
            }
            normName = value;

            if (Action.count("userId = ?1 and name = ?2 and id != ?3", action.userId, normName, id) > 0L) {
                return new ActionResult.DuplicateName(normName);
            }
        }
        if (colour != null && ActionValidation.isColourInvalid(colour)) {
            return new ActionResult.InvalidColour();
        }

        if (normName != null) {
            action.name = normName;
        }
        if (colour != null) {
            action.colour = colour;
        }
        action.persist();

        LOGGER.info("Action updated: {} (colour={}) for user {}", action.id, action.colour, user.email);
        return new ActionResult.Success(action);
    }

    /**
     * Hard-deletes an owned action and every log entry recorded against it (there is no soft-delete).
     *
     * @param user the acting user
     * @param id   the action's id
     * @return the outcome
     */
    ActionResult delete(final User user, final UUID id) {
        final Action action = findOwned(user, id);
        if (action == null) {
            return new ActionResult.NotFound();
        }
        // Remove the action's logged entries first, then the action itself.
        ActionLog.deleteByAction(action.userId, action.id);
        // The action's own figures go with it and every other subject's are unaffected - but the cache is keyed per user, so the whole set drops
        // and the next Stats read rebuilds it. A rename or recolour needs no such call, since neither is stored.
        SubjectStatsCache.invalidate(action.userId);
        action.delete();
        LOGGER.info("Action deleted: {} for user {}", action.id, user.email);
        return new ActionResult.Success(action);
    }

    /**
     * Suggests a colour visibly distinct from every colour the user has already given something (the rules are {@link ActionColours}). "Already in
     * use" means their actions' colours <em>and</em> their note colour: the two are drawn on the same calendar, so an action dot in the note
     * marker's colour is exactly the confusion the distance rules exist to prevent. This only reads - nothing is persisted, and a repeated call is
     * free to return a different colour.
     *
     * @param user the acting user
     * @return the suggested {@code #rrggbb} colour
     */
    String suggestColour(final User user) {
        final Collection<String> inUse = new ArrayList<>(Action.distinctColours(user.id));
        inUse.add(user.noteColour);
        // A generator of its own rather than ThreadLocalRandom.current(): that instance stays correct only while it never leaves the calling
        // thread, a contract this method can't enforce once it hands the instance elsewhere. One suggestion, one short-lived generator - no
        // thread-confined object gets passed around.
        return ActionColours.suggest(inUse, new SplittableRandom());
    }

    // Blank and over-long keep their own banners since both surfaces already word them; every content-rule rejection carries the shared
    // pipeline's generated message, so a rule added to ACTION_NAME later needs no change here.
    private static ActionResult nameRejection(final TextOutcome.Failure failure) {
        return switch (failure) {
            case final TextOutcome.Blank _ -> new ActionResult.BlankName(failure);
            case final TextOutcome.TooLong _ -> new ActionResult.NameTooLong(failure);
            case final TextOutcome.TooShort _, final TextOutcome.RuleFailed _ -> new ActionResult.InvalidName(failure);
        };
    }

    /**
     * Resolves an action only if it is owned by the user, so one user can never read or mutate another's action.
     *
     * @param user the acting user
     * @param id   the action's id
     * @return the owned action, or {@code null} when it does not exist or belongs to someone else
     */
    @Nullable
    Action findOwned(final User user, final UUID id) {
        return Action.<Action>find("id = ?1 and userId = ?2", id, user.id)
                .firstResult();
    }
}
