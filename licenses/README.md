# Licenses

The app carries the terms of everything it is made of in `assets/licenses` of
the APK: its own `LICENSE` and `NOTICE`, and `THIRD-PARTY-NOTICES.txt`. The
same file is published with every release. The build writes it
(`buildSrc/src/main/kotlin/ThirdPartyNotices.kt`, wired in
`app/build.gradle.kts`) from:

- the Java and Kotlin libraries of the variant: each with the license files of
  its Maven group in `android-libraries.txt`, and the license and notice files
  it carries inside its jar or aar. A library whose group is not in the table
  stops the build;
- the Go modules of the core, which `scripts/notices` lists with their license
  and notice files;
- the sections kept here as they are: `FONTS.txt`, `IMAGES.txt`, `DATA.txt`
  (the geo databases) and `CERTIFICATES.txt` (the root certificates the core
  embeds).

When a new font, image set or data file comes into the app, its terms go into
the matching section. `Nunito-OFL.txt` is the font's own license file.
