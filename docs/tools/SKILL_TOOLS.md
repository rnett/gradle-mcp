[//]: # (@formatter:off)

# Skill Tools

Tools for managing Gradle MCP skills.

## install_gradle_skills

Installs or updates this server's agent skills, which teach Gradle workflows with these tools, into an agent's skills directory, one subdirectory with a `SKILL.md` per skill.
Installed copies don't update with the server, so call this again after the server updates, or when a result says the copies in a directory are older.
An agent whose skill list already has these skills from this server, such as `gradle:using-gradle`, needs no copies, unless the developer wants them for another agent, scripted runs or sessions without the server's skills.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "directory": {
      "type": "string",
      "description": "The absolute path of the agent's skills directory. `~` isn't expanded, so give the full path."
    },
    "replaceOld": {
      "type": "boolean",
      "description": "Replaces skills this server installed earlier in the directory (default true); with false, a skill whose directory already exists is skipped."
    }
  },
  "required": [
    "directory"
  ],
  "type": "object"
}
```


</details>




