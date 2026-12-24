# Remote UI v1

The Kotlin/JVM module `:remote-ui` contains the authoring DSL and the JSON schema. Authors upload declarative JSON, translations, palettes and PNGs. The server compiles AndroidX Remote Compose documents for authenticated readers. It never runs uploaded code. See ANDROID_CLIENT_API.md §§12–13 for the contract.

## Work on the support screen

1. Edit `src/test/kotlin/ru/gohasoft/wanderingtable/remoteui/SupportLayout.kt`. Use string keys and semantic colors. The only parameter is `Parameter.phone`. The only action is `dial` (host action 1).
2. Run `./gradlew generateSupportLayout` with JDK 17. Review `build/remote-ui/support/layout.json`, then copy it to `src/main/resources/support/layout.json` for packaging. Update the independent fixture under `src/test/resources/remote-ui/support` when the example changes.
3. Edit UTF-8 `messages_en.properties` and `messages_ru.properties` separately. Use the literal placeholder `{phone}` exactly once where declared. Supply a complete set of referenced keys for each locale. No values are inherited from another dictionary. Resource names resolve only in the explicit map in `SupportDocumentService`.
4. Run `./gradlew test --tests '*RemoteDocumentsTest' --tests '*SupportDocumentTest' --tests '*SupportContractTest' bootJar`. Run `./gradlew test --tests '*SupportIntegrationTest'` with Docker. The migration test pins the four original alpha26 binaries by digest. Review and update snapshots only for intentional changes. Verify new bytes in Android's `SupportScreenTest` before shipping.

Bundled support resources are the fallback until a club manager creates the reserved `support` document. Creation captures these resources as the initial release and editable draft. A new component or screen starts with the default palette and no active release.

## Local checks and publishing

Use JDK 17 from the server root. For a new layout, edit the typed Kotlin example and run `generateSupportLayout`. For validation, put the resulting `layout.json` in a directory with `messages_en.properties`, one `messages_<tag>.properties` per additional locale, all referenced PNGs and optionally `palette.properties`. Validation renders both modes with a demo number and checks the resulting documents locally.

```powershell
.\gradlew.bat generateSupportLayout
.\gradlew.bat remoteUi --args="validate src/main/resources/support"
.\gradlew.bat remoteUi --args=help
```

For HTTP commands set `REMOTE_UI_URL` to the server base URL and provide the manager's access token via `REMOTE_UI_TOKEN` in the environment. The client accepts HTTPS and loopback HTTP. Keep the token out of command history. Each command prints the server response. Supply the returned `editVersion` to the next mutation. If it is stale, inspect `draft` before retrying.

Example for a fresh club. Create `support` once. Prepare a complete French dictionary locally.

```powershell
.\gradlew.bat remoteUi --args="create support SCREEN"
.\gradlew.bat remoteUi --args="draft support"
.\gradlew.bat remoteUi --args="put support 1 locales/fr messages_fr.properties"
.\gradlew.bat remoteUi --args="publish support 2"
.\gradlew.bat remoteUi --args="put support 3 resources/headset.png new-headset.png"
.\gradlew.bat remoteUi --args="publish support 4"
.\gradlew.bat remoteUi --args="revisions support"
.\gradlew.bat remoteUi --args="rollback support 5 <revision-uuid>"
```

For a new component see the news card example below. Upload each dictionary and resource before publishing. The `put` command also accepts `palette`. Use `delete ID VERSION locales/fr` or `delete ID VERSION resources/old.png` to remove obsolete files from a draft. Rollback keeps draft edits. Only the original owner with a current `CLUB_MANAGER` role can update a document.

## Persistence

PostgreSQL stores the mutable draft and active pointer in `remote_ui_documents`. A row lock serializes changes to one document. Each immutable `remote_ui_releases` row captures the source bytes and a manifest referencing `remote_ui_binaries`. A publish validates before saving any new variants. The transaction commits the binaries, release and active pointer together. Reads resolve the pointer in the database on every request. Unchanged locales reuse binary IDs across releases when the shared inputs match. A release retains the configured phone number in its compiled bytes. Republish after changing the number and account for it when selecting a rollback target.

History is retained indefinitely. Include all three tables in backups. Changing rendering semantics requires bumping the render key in `RemoteUiSources.compile`. Run `./gradlew test --tests '*RemoteUi*' --tests '*RemoteDocumentsTest' --tests '*Support*Test'` with Docker. The restart test starts two application contexts in sequence against one dedicated PostgreSQL container.

## Limits

| Input | Bound |
|---|---|
| JSON | 64 KiB, 8 levels, 64 nodes, column root |
| Text | 12–48 sp, 0–96 dp vertical padding |
| Dictionary | 32 KiB UTF-8 per locale, 2048 characters per rendered value |
| Locales | Up to 16 canonical language tags, including en |
| Palette | 2 KiB UTF-8 properties, four opaque colors per mode |
| PNG | Up to four image nodes, 512 KiB per resource, at most 1024 px per side |
| Displayed image | 1–360 dp wide and 1–512 dp tall |
| Output | 1 MiB per binary document |

Colors mirror `WanderingTableTheme`. The native host owns the page background, scrolling and app bar. Keep the UTF-8 JVM setting on JDK 17 because alpha26 uses the platform charset.

## News card example

Run `./gradlew generateNewsCard` to build the sample in `build/remote-ui/news-card`.
The two dictionaries and layout describe a complete card. The four local `.rc` files
are test fixtures. Only the JSON and dictionaries go into the draft.

Using the CLI above with a manager account, run these operations in order.

```text
create club-card COMPONENT
put club-card 1 layout build/remote-ui/news-card/layout.json
put club-card 2 locales/en build/remote-ui/news-card/messages_en.properties
put club-card 3 locales/ru build/remote-ui/news-card/messages_ru.properties
publish club-card 4
```

With news publishing permissions, include `"cardDocumentId": "club-card"` in
`POST /notes` alongside the ordinary title and content. Section 7 of
`ANDROID_CLIENT_API.md` covers updates and removal. The host opens the article
on tap and ignores document actions.
