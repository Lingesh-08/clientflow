import { expect, test, type Page } from "@playwright/test";
import { randomBytes } from "node:crypto";

const id = randomBytes(4).toString("hex");
const password = randomBytes(8).toString("hex");
const shots = process.env.SHOTS_DIR ?? "test-results";

async function signIn(page: Page, workspace: string, email: string) {
  await page.getByLabel("Workspace").fill(workspace);
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
}

const logout = (page: Page) => page.getByRole("button", { name: "Log out" }).click();

test("three portals, two levels of isolation", async ({ page }) => {
  const pageErrors: string[] = [];
  page.on("pageerror", (e) => pageErrors.push(e.message));
  page.on("dialog", (d) => d.accept());
  const agency = `north-${id}`;

  await page.goto("/");
  await page.screenshot({ path: `${shots}/1-login.png` });
  await page.getByRole("button", { name: "Create a new agency" }).click();
  await page.getByLabel("Agency name").fill("North Studio");
  await page.getByLabel("Workspace").fill(agency);
  await page.getByLabel("Your name").fill("Demo Admin");
  await page.getByLabel("Email").fill("admin@example.com");
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Create workspace" }).click();
  await expect(page.getByRole("heading", { name: "Clients" })).toBeVisible();

  await page.getByRole("link", { name: "People" }).click();
  await page.getByLabel("Name", { exact: true }).fill("Demo Manager");
  await page.getByLabel("Email").fill("manager@example.com");
  await page.getByLabel("Temporary password").fill(password);
  await page.getByRole("button", { name: "Add person" }).click();
  await expect(page.getByRole("cell", { name: "manager@example.com" })).toBeVisible();

  await page.getByRole("link", { name: "Clients" }).click();
  for (const name of ["Kaveri Textiles", "Deccan Foods"]) {
    await page.getByLabel("Client name").fill(name);
    await page.getByRole("button", { name: "Add client" }).click();
    await expect(page.getByRole("cell", { name, exact: true })).toBeVisible();
  }
  const assign = page.getByLabel("Manager for Kaveri Textiles");
  await assign.selectOption({ label: "Demo Manager" });
  await expect(assign).toBeEnabled();
  await expect(assign.locator("option:checked")).toHaveText("Demo Manager");
  await page.screenshot({ path: `${shots}/2-admin.png` });

  await page.getByRole("link", { name: "People" }).click();
  await page.getByLabel("Name", { exact: true }).fill("Demo Client");
  await page.getByLabel("Email").fill("client@example.com");
  await page.getByLabel("Temporary password").fill(password);
  await page.getByRole("combobox", { name: "Role" }).selectOption("CLIENT");
  await page.getByRole("combobox", { name: "Company" }).selectOption({ label: "Kaveri Textiles" });
  await page.getByRole("button", { name: "Add person" }).click();
  await expect(page.getByRole("cell", { name: "client@example.com" })).toBeVisible();

  await page.getByRole("link", { name: "Audit log" }).click();
  await expect(page.getByRole("cell", { name: "client updated" })).toBeVisible();
  await logout(page);

  await signIn(page, agency, "manager@example.com");
  await expect(page.getByRole("cell", { name: "Kaveri Textiles" })).toBeVisible();
  await expect(page.getByText("Deccan Foods")).toHaveCount(0);
  await page.goto("/admin/team");
  await expect(page).toHaveURL(/\/manager$/);
  await logout(page);

  await signIn(page, agency, "client@example.com");
  await expect(page.getByRole("heading", { name: "Kaveri Textiles" })).toBeVisible();
  await expect(page.getByText("Deccan Foods")).toHaveCount(0);
  await page.setViewportSize({ width: 375, height: 780 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(375);
  await page.screenshot({ path: `${shots}/3-client-phone.png` });
  await page.reload();
  await expect(page.getByRole("heading", { name: "Kaveri Textiles" })).toBeVisible();
  expect(await page.evaluate(() => document.cookie)).toBe(""); // HttpOnly
  await logout(page);

  await signIn(page, `missing-${id}`, "admin@example.com");
  await expect(page.getByRole("alert")).toHaveText("Wrong workspace, email or password");

  await page.getByRole("button", { name: "Create a new agency" }).click();
  await page.getByLabel("Agency name").fill("South Labs");
  await page.getByLabel("Workspace").fill(`south-${id}`);
  await page.getByLabel("Your name").fill("Other Admin");
  await page.getByLabel("Email").fill("admin@example.com");
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Create workspace" }).click();
  await expect(page.getByText("No clients yet.")).toBeVisible();

  expect(pageErrors).toEqual([]);
});
