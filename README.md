# MostWanted 2.0.0

MostWanted is a Paper plugin for player-created item bounty contracts, with an inventory GUI and global announcements.

## Commands
- `/bounty` or `/mw`: open the bounty menu.
- `/bounty reload`: reload configuration (admin).

## Current features
- Create a bounty by selecting an online player and confirming the item held in the main hand.
- Browse active bounties and manage your own contracts.
- Claim pending item rewards from the GUI.
- Attribute player kills, player projectiles, and player-sourced TNT.
- Announce new contracts globally.
- On bounty completion, play a lightning-thunder sound, then the Yearn goat-horn sound, followed by a global chat announcement.
- Preserve legacy `friendbounty.use` and `friendbounty.admin` permissions.

## Upgrade from FriendBounty
Stop the server before installing. On first start, MostWanted attempts to copy `config.yml` and `data.yml` from `plugins/FriendBounty/` into `plugins/MostWanted/` if the destination files do not exist. Keep the old folder as a backup until you verify your bounties and pending rewards.

Do not delete `plugins/FriendBounty/` until migration has been verified.

## Build
The GitHub Actions workflow builds the root Gradle project and uploads `MostWanted-2.0.0.jar`.
