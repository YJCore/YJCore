# YJCore readiness criteria

I will only declare the plugin **ready for use** when all of the following are true:

1. **Source stability**
   - No known blocking syntax/features remain for the chosen compatibility baseline.
   - Core module lifecycle is stable (enable/disable/restart).
   - Lang keys are wired for all player/admin-facing chat messages.

2. **Build validation**
   - The project builds successfully in a real Gradle environment against the target API(s).
   - The output JAR is produced without compile errors.

3. **Runtime smoke testing**
   - Startup succeeds on the target server.
   - Core commands respond correctly.
   - Major modules load without startup exceptions.

4. **Feature verification**
   - Rank
   - Achievements
   - EnderChest
   - TPA
   - Death/Corpses
   - Home
   - Scoreboard
   - Clan
   - Bank
   - Portal

5. **Compatibility verification**
   - A modern baseline build works on current Spigot/Paper.
   - If legacy support is claimed, legacy-specific compatibility is verified in practice, not just by source review.

Until these conditions are met, the project should be treated as **in active development**, not as a final production-ready release.
