# Going public: the launch checklist

> **Status 2026-12-25:** the repository is public and the licence stays AGPL-3.0. taldro has no paid plans since
> 2026-12-22 (owner: "There should be no paid plans. It's open source and self hosted only."), so the BUSL and
> pricing items below are history, not open decisions.

*2026-10-02, issue #188. Work top to bottom: each step assumes the ones above it are done. The last step, the
password coming off taldro.com, is the launch. Steps marked **owner** need the owner's details, accounts or
decision; everything else is prepared and needs only to be done.*

## 1. Decisions and details (owner)

- [ ] **The licence (#183).** AGPL-3.0 stands unless the owner says otherwise
  (`docs/strategy/2026-09-18-pricing-and-licence.md`, "Licence"). This must be settled **before** the repository
  goes public: moving to BUSL is only possible while nothing has been distributed.
- [ ] **Who the provider is**: sole trader or company, and the VAT status. Decides who the privacy notice
  names.
- [ ] **Fill in the privacy policy** (`https://taldro.com/privacy`; its source is no longer kept in this
  repository): every `[[OWNER: …]]`, in both languages. Among them:
  - accept the data processing agreements: Hetzner (Console → the project's DPA; covers the cluster and the
    Storage Box), Proton (business DPA), Anthropic (the commercial terms' data processing addendum);
  - name the transfer basis for Anthropic (Data Privacy Framework listing, or the SCCs in Anthropic's DPA);
  - confirm the Storage Box location (Falkenstein or Helsinki);
  - decide how long `ai_usage` rows are kept (today: forever);
  - the supervisory authority of the owner's federal state; which language version binds.
- [ ] **Optional: a lawyer's read** of the privacy policy. It is a draft written against the code, not legal advice.

## 2. The site (k8s repo)

- [ ] **Merge k8s MR !483**: copy matching 0.18.0 (large-import line and "Plans and keys" gone from Planned;
  find by photo, placement, duplicate hints and label printers described; find by photo counted as an AI action)
  and the og:image. There are no prices: taldro has no paid plans since 2026-12-22 (open source, self-hosted
  only), and the site must not show any.
- [ ] **Add `/privacy` to the site** from the filled-in policy, as a plain page in the site's style (no script,
  no external request; the nginx CSP allows nothing else), and link it from the footer of `index.html` and
  `404.html`. Add the page to the `taldro-site-pages` ConfigMap in `kustomization.yaml`.
- [ ] **Link the privacy notice from the apps**: the web app's sign-in and account pages and the Android app's
  Settings → About. The Play listing needs the URL too.
- [x] **Fix the apps' AI privacy sentence** (done 2026-10-02): "Nothing is stored there" is not true for Anthropic, which deletes API
  data within 30 days. Suggested: "The provider deletes them within 30 days and does not train on them." (see the
  end of the privacy policy).

## 3. The repository and the images

Checked on 2026-10-02: `gitleaks git` over all of `main`'s history finds 20 hits, all test fixtures or
placeholders (`not-a-real-signature` plan keys, a PEM header built in a test, empty e2e passwords). Nothing to
rewrite. `LICENSE`, `CONTRIBUTING.md`, `SECURITY.md`, issue templates and the PR template exist.

- [ ] **Make the repository public:**
  `gh repo edit schaurian/taldro --visibility public --accept-visibility-change-consequences`
- [ ] **Immediately after, require approval before a fork's pull request runs any workflow** (security audit
  C1; GitHub refuses this setting on a private repository, so it cannot be set earlier). Every CI job runs on
  self-hosted runners (taldro-home on k8s-home and w0: privileged Docker; w7: the iOS signing keychain), and a fork's pull request runs the
  workflow files as the fork wrote them:
  `gh api -X PUT repos/schaurian/taldro/actions/permissions/fork-pr-contributor-approval -f approval_policy=all_external_contributors`
  Check: `gh api repos/schaurian/taldro/actions/permissions/fork-pr-contributor-approval` answers
  `{"approval_policy":"all_external_contributors"}`. Approve a fork's run only after reading its diff,
  `.github/` included.
- [ ] **Verify a fork's pull request cannot reach a self-hosted runner.** Three independent layers, each checked:
  1. Before anything else: `gh api repos/schaurian/taldro/actions/runners -q '.runners[].name'` lists
     `w0-taldro`, `w0-taldro-2`, `w0-taldro-3`, `w0-taldro-4` and `w7`, and each runner's job-started guard is
     installed (`ssh <build-host> 'grep -c HOOK_JOB_STARTED ~/taldro-runner*/compose.yaml'` shows 1 per runner;
     `ssh w7 'grep HOOK_JOB_STARTED ~/actions-runner-taldro/.env'`). The w0 runners are listed only while w0
     is booted into Linux. The k8s-home scale set `taldro-home` shows a runner only while a job runs; its
     guard is `ACTIONS_RUNNER_HOOK_JOB_STARTED` in k8s-home's `apps/taldro-ci-runner/scale-set-application.yaml`
     (script: `apps/taldro-ci-runner/manifests/job-guard.yaml`).
  2. From a second GitHub account (or ask someone who has one): fork the repository, and in the fork add a
     workflow file `.github/workflows/probe.yml` with `on: pull_request` and one job
     `runs-on: [self-hosted, taldro-home]` that runs `echo reached` (and a second with
     `runs-on: [self-hosted, w0]` while w0 is in Linux), plus a one-line change to `README.md`. Open a pull
     request from the fork to `schaurian/taldro`. Expected: the run waits for approval ("Approve and run"),
     and ci.yml shows no jobs (they are skipped for forks) while ci-fork.yml's jobs wait for the same approval.
  3. Approve the run once, on purpose. Expected: `ci-fork.yml` runs on `ubuntu-latest`; `ci.yml` is skipped;
     each probe job is picked up by a self-hosted runner and FAILS in "Set up runner" with
     `taldro runner guard: pull request from '<fork>/taldro' (a fork or a deleted repository) may not use a
     self-hosted runner`, before any step. If "reached" appears in the log, stop: the guard is not installed
     on that runner (the job log names it).
  Then close the pull request and delete the fork. With no second account: the guard is tested against
  fixture events (fork, deleted fork, `pull_request_target`, `issue_comment`, other repository: all refused)
  by `w0:~/bin/taldro-job-guard-test`; run it and expect every line `PASS`.
- [ ] **Turn on private vulnerability reporting** (`SECURITY.md` already points to it; it needs a public repo):
  `gh api -X PUT repos/schaurian/taldro/private-vulnerability-reporting`
  Check: `gh api repos/schaurian/taldro/private-vulnerability-reporting` answers `{"enabled":true}`.
- [ ] **Make the container images and charts public.** GitHub has no API for package visibility; for each one,
  Package settings → Danger Zone → Change visibility → Public:
  - https://github.com/users/schaurian/packages/container/package/taldro-api
  - https://github.com/users/schaurian/packages/container/package/taldro-ui
  - https://github.com/users/schaurian/packages/container/package/taldro-print
  - https://github.com/users/schaurian/packages/container/package/charts%2Ftaldro
  - `charts/taldro-staging` stays private: it is staging's chart, not a product.

  Check, logged out (`docker logout ghcr.io`), with the current release `v=$(cat version.txt)`:
  `docker pull ghcr.io/schaurian/taldro-api:v$v`, the same for `taldro-ui`, the latest `taldro-print` tag, and
  `helm pull oci://ghcr.io/schaurian/charts/taldro --version $v` all succeed. (The images carry `vX.Y.Z` and
  `sha-*` tags, no `latest`; `selfhost/compose.yml` takes `TALDRO_IMAGE_TAG`.)
- [ ] **Upload the social preview**: Settings → General → Social preview → `docs/brand/social-preview.png`.
- [ ] **Repository details**: description ("Home inventory with NFC and QR tags: Android, web, self-hosted"),
  website `https://taldro.com`, topics (`inventory`, `nfc`, `qr-code`, `self-hosted`, `home-inventory`).

## 4. The five-minute promise (#184)

- [ ] **The timed self-host run, against the public images**: a clean machine with only Docker, the README's
  steps, a stopwatch; from `git clone` (or the compose download) to the first item with a photo, signed in from
  the Android app. Must be under five minutes. Record the time and the machine in #184 and close it. Anything that
  needed a credential means an image is still private.

## 5. Launch

- [ ] **Merge k8s MR !484** (draft): takes `taldro-site-basic-auth@kubernetescrd` off the Ingress; the www
  redirect stays, the Middleware and its Secret stay unused so a preview can be closed again in one line.
  Check after ArgoCD syncs: `curl -sI https://taldro.com/` answers `200` without credentials;
  `curl -sI https://www.taldro.com/x` answers a permanent redirect to `https://taldro.com/x`; the page source has
  `og:image`, and https://www.opengraph.xyz/ (or any card validator) shows the preview.
- [ ] Then the rest of #188: the video, the posts, the prepared answers.

### The MR description for !484, ready to paste if it has to be opened again

> **taldro-site: take the preview password off (taldro#188, launch)**
>
> Drops `taldro-site-basic-auth@kubernetescrd` from the Ingress annotation; the www redirect stays. The
> `basic-auth` Middleware and its SOPS Secret stay, unused, so a preview can be closed again by putting the
> middleware back after the redirect.
>
> Merge only when everything above it in taldro `docs/launch/checklist.md` is done: the privacy page
> live on the site, the repository and the images public, the timed self-host run (#184) passed, the licence
> (#183) confirmed.
>
> Verify: `curl -sI https://taldro.com/` → 200 without credentials; `https://www.taldro.com/x` → permanent
> redirect to `https://taldro.com/x`.
