# Privacy in Hearth Editor for Android

For local editing, import a file from your device and use the editor or an installed on-device model. **Check the selected provider and server before starting an AI action.** Choosing a local chat model does not change the settings for LayerGen, cloud product demos or SVG tracing.

## What stays on your device

Hearth stores projects, imported media, edits, drafts, previews, job records and project chat in app storage. Chat can contain sensitive text and tool results. The app uses ordinary local files for projects and chats. It disables Android backup in the [manifest](app/src/main/AndroidManifest.xml).

Local inference can use temporary images in the app cache. Hearth tries to delete these after use. Interrupted work may leave temporary files. Installed model weights and resumable downloads occupy app storage separately.

## When data leaves the device

| Action | Recipient and data |
| --- | --- |
| Check or import a direct MP4 link | The source and any accepted redirect hosts receive requests for the URL. Even checking the link contacts the source. |
| Download models | Hugging Face, GitHub or their download hosts receive file requests. You can also import supported models from local files. |
| Check a provider or refresh models | The selected provider receives an authenticated request. A remote server health check can also use its configured token. |
| Send a cloud chat message | DeepSeek or OpenRouter receives the prompt, recent project messages for that provider, project details and tool results. Switching models at the same provider can reuse that history. Standard chat does not attach media files. OpenRouter can route requests to the selected model provider. |
| Choose **Send both previews** | DeepSeek receives your question and the two displayed images in a separate request. Video reviews use two stills. |
| Choose **Send samples & preview** for a cloud product demo | OpenRouter and the selected model provider receive your brief and sampled screen images. Check for private details in recordings. |
| Start a LayerGen split | The configured server receives a flattened canvas PNG, instructions and split settings. |
| Start remote SVG tracing | The configured vLLM server receives the input PNG and tracing request, including any partial SVG for continuation. Choosing a project in **Vectorize** can start this immediately. Select on-device tracing to keep the input local. |

Exports and shares go to the app or storage provider you choose, which may sync files elsewhere. Project bundles can include original assets and edit history. Check exported metadata before sharing. Photo export offers **Strip EXIF / XMP**.

## Keys and removal

In **Agents → Settings → AI models**, remove unused provider keys or disconnect a server. Hearth encrypts saved tokens with Android Keystore keys. Server addresses and model names are ordinary preferences. Keep secrets out of URLs and prompts. Saving a different server base address clears the previous token for that service. Enter a fresh token if needed.

**Use HTTPS.** The [network configuration](app/src/main/res/xml/network_security_config.xml) allows cleartext HTTP for self-hosted setups. HTTP exposes images, instructions and tokens to anyone who can read the traffic. Use it only on a trusted local connection.

Back up projects you want to keep before clearing app storage. Clearing storage removes local projects, chats, settings and downloaded models. Exports, shared copies and information already sent to providers are separate. For remote retention or deletion, check with the service operator. Removing a local key does not revoke it at the provider.
