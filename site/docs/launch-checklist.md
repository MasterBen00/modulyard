# Modulyard launch checklist

Use this when the app revision is ready to test. Record the revision and date before marking checks complete.

- App revision
- Marketing site revision
- Review date

## Verify fresh installs and practice sales

`node dev.mjs check-generator` in the app’s folder generates, tests, and starts apps from the kits. Run it for the release first.

- [ ] **Start a fresh Wholesale app.** Generate the kit in an empty folder, run `node dev.mjs full`, sign in as the sample owner, and open Harbour Wholesale. Follow the [first-run instructions](../src/components/WholesaleFirstRun.astro).
- [ ] **Start a fresh Retail shop app.** Generate it in a separate empty folder, run `node dev.mjs full`, and verify that the sample till opens. Follow the [Retail first-run instructions](../src/pages/how-it-works/retail/index.astro).
- [ ] **Complete a Wholesale sale.** Use an item with available stock. Accept a quote, confirm and deliver the order, post an invoice and payment, then verify the open balance is zero.
- [ ] **Complete a Retail sale.** Open a shift, sell a stocked item, and match the receipt to the sale. Check the stock movement at the till’s warehouse and close the shift with the counted cash.

## Match the site to the app revision

- [ ] **Check the kits.** `npm run check` compares modules, roles, and dependencies with the app. Check the module copy, finder, and commands for both named starter kits and custom module selections.
- [ ] **Check the demos and guides.** Verify screenshots, labels, workflow states, roles, and setup instructions against the release. Use sample data in screenshots. Update claims for features that aren’t ready.

## Review the customer experience

- [ ] **Desktop.** From the homepage, find a kit, follow a screenshot walkthrough, and find the setup requirements. Check keyboard focus, readable text, and the 404 page.
- [ ] **Mobile.** Repeat the path at phone width. Test the menu, screenshot enlargement, checklists, and command blocks. Look for clipped text, horizontal scrolling, or hard-to-tap controls.
- [ ] **Sharing and downloads.** Open a copied kit configuration in a new tab and confirm the app name and module choices are restored. Download the migration worksheet and open the CSV.

## Verify the release build

- [ ] **Build locally.** Run the three commands below from `modulyard/site`. Check that the preview has `noindex` and that page links and assets pass the release check.
- [ ] **Check what visitors can access.** Use the screenshot walkthroughs by default. Configure any public download, hosted demo, or early-access destination after it’s ready and approved. A hosted sample app should use resettable sample data.
- [ ] **Confirm launch settings.** Record the app revision that passed both fresh installs. Verify the intended host, HTTPS domain, social preview, and indexing settings. Once publishing is approved, check HTTPS, direct links, and 404 behavior on the chosen host before announcing it.

```powershell
npm run check
npm run build
npm run check:release
```

### Maintainer reference

- On the current local workspace, the sample ERP can be opened directly at [localhost:8088](http://localhost:8088/) when it is running. The marketing site uses its own screenshot walkthroughs.
- Set `SITE_URL` to the public HTTPS origin when one is chosen. Set `PUBLIC_SITE_INDEXABLE=true` for the approved public build to advertise its sitemap. Use host access controls for private previews.
- Set `PUBLIC_SOURCE_URL` to the public code repository. The homepage, starter guide, and footer then link to it.
- Set `PUBLIC_DEMO_URL` only for a hosted sample app. Set `PUBLIC_ACCESS_URL` and, optionally, `PUBLIC_ACCESS_LABEL` for an approved download or early-access destination.
- A portfolio can link to the standalone case study once the public URL is available.
