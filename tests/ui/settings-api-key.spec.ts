import { test, expect } from "../helpers/fixtures"

test.describe("API key", () => {
    test("creates, shows, regenerates and deletes a key", async ({ authenticatedPage: page }) => {
        await page.goto("/settings")
        const panel = page.locator("#api-key-panel")
        const key = page.locator("#api-key-value")
        const view = panel.locator('[data-api-key-state="view"]')

        await panel.getByRole("button", { name: "Create" }).click()
        await expect(key).toHaveValue(/^diurnal_/)
        const firstKey = await key.inputValue()

        // Hidden until asked for, and still there after a reload.
        await page.reload()
        await expect(key).toHaveAttribute("type", "password")
        await panel.getByRole("button", { name: "Show API key" }).click()
        await expect(key).toHaveAttribute("type", "text")
        await expect(key).toHaveValue(firstKey)
        await panel.getByRole("button", { name: "Show API key" }).click()
        await expect(key).toHaveAttribute("type", "password")

        // Regenerating asks first, and Cancel changes nothing.
        const regenerate = panel.locator('[data-api-key-state="regenerate"]')
        await view.getByRole("button", { name: "Regenerate" }).click()
        await expect(regenerate).toBeVisible()
        await expect(view).toBeHidden()
        await regenerate.getByRole("button", { name: "Cancel" }).click()
        await expect(view).toBeVisible()
        await expect(regenerate).toBeHidden()

        await view.getByRole("button", { name: "Regenerate" }).click()
        await regenerate.getByRole("button", { name: "Regenerate" }).click()
        await expect(key).not.toHaveValue(firstKey)
        await expect(key).toHaveValue(/^diurnal_/)

        await view.getByRole("button", { name: "Delete" }).click()
        await panel.locator('[data-api-key-state="delete"]').getByRole("button", { name: "Delete" }).click()
        await expect(panel.getByRole("button", { name: "Create" })).toBeVisible()
        await expect(key).toHaveCount(0)
    })

    test("copies the key without revealing it", async ({ authenticatedPage: page, context }) => {
        await context.grantPermissions(["clipboard-read", "clipboard-write"])
        await page.goto("/settings")
        await page.locator("#api-key-panel").getByRole("button", { name: "Create" }).click()
        const key = page.locator("#api-key-value")
        await expect(key).toHaveValue(/^diurnal_/)

        await page.locator("#api-key-panel").getByRole("button", { name: "Copy" }).click()
        await expect(page.locator("#account-status")).toHaveText("Copied")
        expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(await key.inputValue())
        await expect(key).toHaveAttribute("type", "password")
    })
})
