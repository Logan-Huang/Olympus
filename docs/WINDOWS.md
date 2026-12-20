# Play Olympus on Windows x64

Use one launch method at a time. The packaged app and a source checkout have separate saves. Local Mac models, worlds and EULA choices stay on that Mac. The source server has run on Windows 11 with ten local agents. The installer and signed-in human gameplay still need native testing.

## If you have the private installer

1. Check that [WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/) is installed. For the server, install a **Windows x64 JDK 25** such as [Temurin](https://adoptium.net/temurin/releases/?version=25). Include the JDK on PATH and set `JAVA_HOME` to its folder if Olympus cannot find it. Restart Olympus after installing Java.
2. This test installer is unsigned. Check the file from a trusted source against the [recorded SHA-256](../distribution/README.md) before running it. From the folder containing the download, run `Get-FileHash .\Olympus_0.2.0_x64-setup.exe -Algorithm SHA256` in PowerShell. Stop if the hash differs.
3. Install for your account and open Olympus. **Design studio** works immediately with local design rules and WebGL 2. For the server, open **Settings → Minecraft End User License Agreement** and review the [Minecraft EULA](https://www.minecraft.net/en-us/eula) for this installation. If you agree, check the box and choose **Save acceptance**.
4. Optionally [connect local models](#connect-local-models). Click **Start server** and allow time for the first dependency downloads. Once the controller is ready, choose **Agents → Atlas → Bring online**. Repeat for Athena and Hermes. Try **Messages** or a [construction project](PLAY.md). Save and shut down with **Stop server**.

The installer bundles Node. The packaged app stores its world and backups under `%LOCALAPPDATA%\dev.olympus.desktop`. Git excludes the installer and that private data.

## Connect local models

Install [Ollama for Windows](https://ollama.com/download/windows). Follow the [local-only configuration](https://docs.ollama.com/faq#how-do-i-disable-ollamas-cloud-features) to set the user environment variable `OLLAMA_NO_CLOUD` to `1`. Quit Ollama from the taskbar and restart it. Keep the default loopback address. In a new PowerShell window run

```powershell
ollama pull qwen3:0.6b
ollama pull qwen2.5:1.5b
ollama list
```

With the Minecraft server stopped, open **AI providers → Check Ollama**. Set the shared default to `qwen3:0.6b`, choose `qwen2.5:1.5b` for Athena and click **Save for next launch**. Choose Athena in Design studio to use that model on open design choices. For controller-only options, including external providers, see [provider setup](PROVIDERS.md).

## Run directly from main

Clone the private repository or update an existing checkout. Use a short local path. Run the examples in PowerShell from the repository root. Install [Node 24.x](https://nodejs.org/en/download) version 24.15 or later in that series.

### Quick design preview

```powershell
cd desktop
npm.cmd ci --ignore-scripts
npm.cmd run dev
```

Open the local URL printed by Vite. Choose **Design studio** to generate and export using the manual controls or brief keywords. The browser preview has no native model or server connection. Press Ctrl+C in PowerShell to close it.

### Minecraft with AI players

Install JDK 25 as above and verify that `java -version` and `javac -version` report 25. Review the [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you accept, create the folder `server\run` and a plain text file `server\run\eula.txt` containing `eula=true`. Complete the Ollama steps above if you want the two local models. Omit the two environment assignments for direct instructions only.

```powershell
cd controller
npm.cmd ci --ignore-scripts
$env:OLYMPUS_MODEL = 'qwen3:0.6b'
$env:OLYMPUS_MODELS = '{"Athena":"qwen2.5:1.5b"}'
npm.cmd run dev
```

Wait for server startup, then enter these lines one at a time in the running server console. Wait until the players are online before the group question.

```text
olympus spawn Atlas
olympus spawn Athena
olympus spawn Hermes
olympus status
olympus group talk How are you doing?
```

Type `stop` to save the world and exit. For the full native UI from source see the [Windows build instructions](../distribution/README.md#build-on-the-target-platform).

## Join the running world

On the **same Windows PC**, open a signed-in Minecraft Java **26.4** client and choose **Multiplayer → Direct Connection → 127.0.0.1:25565**. Keep authentication and loopback binding enabled. No remote access or port forwarding is needed. If you cannot connect, check the server has finished starting and only one launcher is running.
