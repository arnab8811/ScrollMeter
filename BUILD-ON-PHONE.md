# Build ScrollMeter using only your Android phone

This project includes a GitHub Actions workflow at `.github/workflows/android-apk.yml`.
GitHub's cloud runner compiles the APK; your phone is only used to upload source and download the result.

## A. Create a GitHub repository
1. In your phone browser, sign in at https://github.com.
2. Create a new public or private repository named `ScrollMeter` (a private repo is fine).
3. Do not add a README, license, or .gitignore during creation.

## B. Upload the extracted project
1. Download and extract `ScrollMeter-Android-Project.zip` using your phone's Files app.
2. Open the repository in Chrome and choose **Add file > Upload files**.
3. Upload the *contents* of the extracted ScrollMeter folder, preserving folders and paths. Make sure `.github/workflows/android-apk.yml` is included. If your browser cannot select folders, use Termux or another Git client to push the extracted folder.
4. Commit the upload to the `main` branch.

## C. Download the APK
1. Open the repository's **Actions** tab.
2. Open the latest **Build ScrollMeter APK** run.
3. Wait for the job to finish successfully.
4. Under **Artifacts**, download `ScrollMeter-debug-apk`.
5. Extract the downloaded artifact ZIP; it contains `app-debug.apk`.
6. Tap the APK to install. Android may ask you to allow installation from that browser or Files app.

## Notes
- This produces a debug APK for personal testing, not a Play Store release.
- Keep the repository private if you do not want the source code public.
- The GitHub Actions workflow runs on GitHub's hosted Linux runner. No Android SDK or Gradle installation is needed on your phone.
- The APK has not been compiled or tested in this workspace.


## Updating an existing GitHub repository to the floating-bubble version
If you already have the ScrollMeter repository cloned in Termux:
1. Copy/replace the project files with this updated package, preserving `.github/workflows/android-apk.yml`.
2. From the project directory run:
   `git add -A`
   `git commit -m "Add floating usage and scroll bubbles"`
   `git push`
3. Open the repository Actions tab and download the artifact from the newest successful run.
