# Hearth Editor name and logo policy

**Use a distinct name and icon for your own app.** The Hearth Editor name, its localized names, the “Hearth” wordmark used in the editor and the arch-and-flame logo identify the official [Hearth Editor project](https://github.com/Sal7one/hearth-editor-oss). The logo includes the launcher icon, its monochrome version and the in-app mark.

## Using the brand

The [GPL-3.0-only software license](LICENSE) grants no trademark rights to these marks, consistent with section 7(e). The project reserves its trademark rights. Unless applicable law permits the use, you need prior written permission from the rights holder to use these marks or confusingly similar versions as branding for a fork, another product, a service or a store listing.

For example, adding “Pro” to the app name or recoloring the launcher icon can still suggest that your fork is an official release. Do not imply that the project publishes, sponsors or endorses your build.

## Sharing and attribution

You may redistribute genuine, unmodified releases under their existing branding in accordance with their licenses. You may also use the name to credit the project, describe compatibility or say “based on Hearth Editor,” and show the app in screenshots, reviews and tutorials. You can keep the original branding in private development builds and keep the original names in source history, internal identifiers and required notices.

This policy preserves the rights to copy, study, modify and redistribute the software, including commercially. It leaves intact all uses permitted by law. Third-party marks and [interface icons](THIRD_PARTY_NOTICES.md#source-and-tooling) retain their own terms.

## Rebranding a fork

- Change the `app_name` resources in the [main](app/src/main/res/) and [release](app/src/release/res/) source sets, including translated labels. Check the release overrides in Arabic and Chinese, which describe the app as official.
- Replace the [launcher artwork](app/src/main/res/drawable/ic_launcher_foreground.xml) used for the [adaptive and monochrome icon](app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml).
- Replace the [in-app logo](core-ui/src/commonMain/kotlin/dev/hearth/core/ui/HearthLogo.kt) and [home wordmark](feature-home/src/commonMain/kotlin/dev/hearth/feature/home/HomeHeader.kt). Review the names in settings, chat, notifications and provider metadata. Use the new branding in your store listing and promotional material.

For permission requests, contact the [project maintainer](https://github.com/Sal7one).
