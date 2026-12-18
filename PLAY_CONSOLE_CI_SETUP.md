# Automatic Google Play Internal Testing Setup (3-Minute One-Time Guide)

GitHub Actions (`.github/workflows/build-apk.yml`) is now pre-wired with `r0adkll/upload-google-play@v1`. Once you complete these 4 one-time steps, **every future `git push origin main` will automatically build, sign, and roll out the new `DostAI-Assistant.aab` to your Play Store Internal Testing track** — and Dost.ai's built-in Google Play In-App Update will automatically prompt your phone!

> **Important Google Rule:** Google's Play Publishing API rejects API uploads until **at least one `.aab` has been uploaded manually in Play Console** to initialize the app on the track. Complete Step 1 first if you haven't rolled out `v1.14` yet.

---

## Step 1 — Manual First Release in Play Console (One Time Only)
1. In Google Play Console → **Dost.ai (`com.kiran.dostai`)** → **Test and release → Testing → Internal testing**.
2. Upload your freshly built `DostAI-Assistant.aab` (`v1.14`, `versionCode 14`) → **Next** → **Save and publish**.

## Step 2 — Create a Google Cloud Service Account JSON Key
1. Open [Google Cloud Console](https://console.cloud.google.com/) (signed in with `kiran10299@gmail.com`).
2. Create or select a project → go to **APIs & Services → Enable APIs and Services** → search for and enable **Google Play Android Developer API**.
3. Go to **IAM & Admin → Service Accounts** → click **+ Create Service Account** (e.g., name `play-ci-uploader`) → click **Create and Continue** → **Done**.
4. Open the created service account → **Keys** tab → **Add key → Create new key → JSON** → download the `.json` key file (and copy the service account's email, e.g. `play-ci-uploader@...iam.gserviceaccount.com`).

## Step 3 — Grant Release Access in Google Play Console
1. Open [Google Play Console → Users and permissions](https://play.google.com/console/users-and-permissions).
2. Click **Invite new users** → paste the service account email from Step 2.
3. Under **App permissions**, add **Dost.ai (`com.kiran.dostai`)** and check:
   - **View app information and download bulk reports (read-only)**
   - **Release to testing tracks** (under **Releases**)
4. Click **Invite user** → **Send invite**.

## Step 4 — Add `PLAY_SERVICE_ACCOUNT_JSON` to GitHub Secrets
1. Open `https://github.com/kiran10299/Dost-AI-Android/settings/secrets/actions`.
2. Click **New repository secret**:
   - **Name:** `PLAY_SERVICE_ACCOUNT_JSON`
   - **Secret:** paste the entire contents of the downloaded `.json` key file.
3. Click **Add secret**.

From now on, pushing any code change to `main` automatically updates both **GitHub Releases** and **Google Play Internal Testing**!
