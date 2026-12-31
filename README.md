# The Stacker

A server-side Fabric mod that merges nearby farm animals into a single stacked mob, so big farms put less load on the server.

mod ฝั่ง server ที่รวมสัตว์ในฟาร์มที่อยู่ใกล้กันเป็นตัวเดียว ฟาร์มใหญ่จะได้ไม่ทำให้ server หนัก ([อ่านภาษาไทย](#ภาษาไทย))

## Features

- Cows, sheep, chickens and pigs of the same kind within 8 blocks merge into one mob named like `Cow x12`
- Babies and adults stack separately, and babies rejoin the adults when they grow up
- Hit a stack and animals split off one by one, up to about 20 around you. They merge again about 10 seconds after the fight ends
- When the visible animal dies, the next one in the stack takes its place
- Feeding a stack or giving it an effect releases all its animals. A lead takes out just one
- An animal named with a name tag leaves its stack
- Sheared sheep regrow wool inside a stack
- Stacks are saved with the world. Operators can run `/stack cleanup` to clear stale stack data

## Versions

| Version | Minecraft | Fabric Loader | Fabric API | Java |
|---|---|---|---|---|
| [3.0.1](https://github.com/dioxygen11/the-stacker/releases/tag/v3.0.1-mc1.20.1) (latest) | 1.20.1 | 0.16.10 or newer | Required | 17 or newer |
| [2.4.0](https://github.com/dioxygen11/the-stacker/releases/tag/v2.4.0-mc1.20.1) | 1.20.1 | 0.16.10 or newer | Required | 17 or newer |
| [2.3.6](https://github.com/dioxygen11/the-stacker/releases/tag/v2.3.6-mc1.21.11) | 1.21.11 | 0.19.2 or newer | Required | 21 or newer |
| [2.2.0](https://github.com/dioxygen11/the-stacker/releases/tag/v2.2.0-mc1.21.11) | 1.21.11 | 0.19.2 or newer | Required | 21 or newer |
| [2.0.0](https://github.com/dioxygen11/the-stacker/releases/tag/v2.0.0-mc1.21.11) | 1.21.11 | 0.19.2 or newer | Required | 21 or newer |
| [1.1.2](https://github.com/dioxygen11/the-stacker/releases/tag/v1.1.2-mc1.21.11) | 1.21.11 | 0.19.2 or newer | Required | 21 or newer |
| [1.0.2](https://github.com/dioxygen11/the-stacker/releases/tag/v1.0.2-mc26.1.2) | 26.1.2 | 0.19.2 or newer | Required | 25 or newer |

Pick the file that matches your Minecraft version. See [CHANGELOG.md](CHANGELOG.md) for what changed.

## Install

**Where it goes:** Server. Players do not need to install it. It also works in single-player.

1. Install [Fabric Loader](https://fabricmc.net/use/).
2. Download the `.jar` for your Minecraft version from [Releases](https://github.com/dioxygen11/the-stacker/releases) and put it in the `mods` folder. Do not use the file ending in `-sources.jar`.
3. Put [Fabric API](https://modrinth.com/mod/fabric-api) for the same Minecraft version in the `mods` folder.

## Known issues

- Stacking probably does not work in the Nether and the End (found by reading the code, not yet confirmed in game)
- Items are not stacked, although the in-game mod description mentions it
- There is no config file. Distances and timings are set in `MobStackManager.java`

## Build from source

You need JDK 21.

```bash
./gradlew build
```

The mod is written to `build/libs/`. The `main` branch targets Minecraft 1.20.1. The older 26.1.2 code is in the `mc-26.1.2` branch.

Development notes are in [STATUS.md](STATUS.md) (Thai).

## ภาษาไทย

mod ฝั่ง server ที่รวมสัตว์ในฟาร์มที่อยู่ใกล้กันเป็นตัวเดียว ฟาร์มใหญ่จะได้ไม่ทำให้ server หนัก

- รวมวัว แกะ ไก่ หมู ชนิดเดียวกันในระยะ 8 บล็อกเป็นตัวเดียว แสดงชื่อเช่น `Cow x12`
- ตัวเด็กกับตัวโตแยกกอง และเด็กที่โตแล้วจะกลับไปรวมกับกองตัวโต
- ตีแล้วแตกออกมาทีละตัว หยุดตีราว 10 วินาทีแล้วรวมกลับ
- ให้อาหารหรือติด effect แล้วแยกทั้งกอง ใช้เชือกจูงแล้วแยกออกมาตัวเดียว
- ข้อมูลกองเก็บไว้กับโลก มีคำสั่ง `/stack cleanup` สำหรับ op

**วิธีลง:** ลง Fabric Loader แล้วโหลดไฟล์ `.jar` ที่ตรงกับเวอร์ชัน Minecraft จาก [Releases](https://github.com/dioxygen11/the-stacker/releases) ไปใส่ในโฟลเดอร์ `mods` พร้อม Fabric API ข้อจำกัดและแผนพัฒนาอยู่ใน [STATUS.md](STATUS.md)

## License

[CC0 1.0](LICENSE)
