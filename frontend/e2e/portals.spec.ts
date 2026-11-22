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

async function inviteAndJoin(page: Page, name: string, email: string, company?: string) {
  await page.getByRole("link", { name: "People" }).click();
  await page.getByLabel("Name", { exact: true }).fill(name);
  await page.getByLabel("Email").fill(email);
  if (company) {
    await page.getByRole("combobox", { name: "Role" }).selectOption("CLIENT");
    await page.getByRole("combobox", { name: "Company" }).selectOption({ label: company });
  }
  await page.getByRole("button", { name: "Create invite link" }).click();
  const url = await page.getByLabel(`Invite link for ${name}`).inputValue();
  await page.screenshot({ path: `${shots}/invite.png` });

  const guest = await page.context().browser()!.newContext(); // a different person's browser
  const tab = await guest.newPage();
  await tab.goto(url);
  await tab.getByLabel("Choose a password").fill(password);
  await tab.getByRole("button", { name: "Join workspace" }).click();
  await expect(tab.getByRole("button", { name: "Log out" })).toBeVisible();
  await tab.goto("/");
  await tab.goto(url);
  await expect(tab.getByRole("alert")).toContainText("used or expired");
  await guest.close();

  await page.reload();
  await expect(page.getByRole("cell", { name: email })).toBeVisible();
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

  await inviteAndJoin(page, "Demo Manager", "manager@example.com");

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

  await inviteAndJoin(page, "Demo Client", "client@example.com", "Kaveri Textiles");

  await page.getByRole("link", { name: "Audit log" }).click();
  await expect(page.getByRole("cell", { name: "client updated" })).toBeVisible();
  await logout(page);

  await signIn(page, agency, "manager@example.com");
  await expect(page.getByRole("cell", { name: "Kaveri Textiles" })).toBeVisible();
  await expect(page.getByText("Deccan Foods")).toHaveCount(0);
  await page.goto("/admin/team");
  await expect(page).toHaveURL(/\/manager$/);

  await page.getByRole("link", { name: "Deliverables" }).click();
  for (const title of ["Design mockups", "Build website"]) {
    await page.getByLabel("Title").fill(title);
    await page.getByRole("combobox", { name: "Client", exact: true }).selectOption({ label: "Kaveri Textiles" });
    await page.getByRole("button", { name: "Add deliverable" }).click();
    await expect(page.getByRole("article", { name: title })).toBeVisible();
  }
  const design = page.getByRole("article", { name: "Design mockups" });
  const build = page.getByRole("article", { name: "Build website" });
  await page.getByLabel("Add a dependency to Build website").selectOption({ label: "Design mockups" });
  await expect(build.getByRole("button", { name: "Start work" })).toBeDisabled();
  await design.getByRole("button", { name: "Start work" }).click();
  await design.getByLabel("What was delivered").fill("Homepage mockup, version one");
  await design.getByRole("button", { name: "Send for approval" }).click();
  await expect(design.getByText("Waiting for client")).toBeVisible();
  await page.screenshot({ path: `${shots}/4-manager-work.png`, fullPage: true });
  await logout(page);

  await signIn(page, agency, "client@example.com");
  await page.getByRole("link", { name: "Deliverables" }).click();
  await expect(page.getByText("Build website")).toHaveCount(0);
  await design.getByLabel("Feedback").fill("Please use a larger logo");
  await design.getByRole("button", { name: "Request changes" }).click();
  await expect(design.getByText("Changes requested")).toBeVisible();
  await logout(page);

  await signIn(page, agency, "manager@example.com");
  await page.getByRole("link", { name: "Deliverables" }).click();
  await expect(design.getByText("Please use a larger logo")).toBeVisible();
  await design.getByLabel("What was delivered").fill("Version two, larger logo");
  await design.getByRole("button", { name: "Send for approval" }).click();
  await expect(design.getByText("Waiting for client")).toBeVisible();
  await logout(page);

  await signIn(page, agency, "client@example.com");
  await page.getByRole("link", { name: "Deliverables" }).click();
  await page.setViewportSize({ width: 375, height: 780 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(375);
  await page.screenshot({ path: `${shots}/5-client-review-phone.png`, fullPage: true });
  await design.getByRole("button", { name: "Approve", exact: true }).click();
  await expect(design.getByText("Approved", { exact: true })).toBeVisible();
  await design.getByRole("button", { name: "History" }).click();
  await expect(design.getByRole("listitem")).toHaveCount(6);
  await page.setViewportSize({ width: 1280, height: 720 });
  await logout(page);

  await signIn(page, agency, "manager@example.com");
  await page.getByRole("link", { name: "Deliverables" }).click();
  await expect(build.getByRole("button", { name: "Start work" })).toBeEnabled();

  await page.getByRole("link", { name: "Invoices" }).click();
  const billing = page.getByRole("form", { name: "New invoice" });
  await billing.getByRole("combobox", { name: "Approved work" }).selectOption({ label: "Design mockups" });
  await billing.getByLabel("Amount before GST").fill("10000");
  await billing.getByRole("button", { name: "Create invoice" }).click();
  await expect(page.getByRole("cell", { name: "₹11,800.00" })).toBeVisible();
  await page.getByText("Monthly billing (0)").click();
  const plan = page.getByRole("form", { name: "Monthly plan" });
  await plan.getByRole("combobox", { name: "Client" }).selectOption({ label: "Kaveri Textiles" });
  await plan.getByLabel("Description").fill("Support retainer");
  await plan.getByLabel("Monthly amount").fill("5000");
  await plan.getByLabel("First invoice date").fill(`${new Date().getFullYear() + 1}-01-05`);
  await plan.getByRole("button", { name: "Start monthly billing" }).click();
  await expect(page.getByText("Monthly billing (1)")).toBeVisible();
  await page.screenshot({ path: `${shots}/6-invoices.png`, fullPage: true });
  await logout(page);

  await signIn(page, agency, "client@example.com");
  await page.getByRole("link", { name: "Invoices" }).click();
  await page.getByRole("button", { name: "Pay", exact: true }).click();
  await expect(page.getByText("Paid (demo)")).toBeVisible();
  await page.setViewportSize({ width: 375, height: 780 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(375);
  await page.setViewportSize({ width: 1280, height: 720 });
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
