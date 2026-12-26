# Help with Modulyard

Bug reports, ideas and code are welcome.

## Tell us about a problem

Open an issue. Say what you did, what you expected and what happened instead. Use sample data in pictures and logs, never details of real customers. For a security problem, follow [SECURITY.md](SECURITY.md) instead.

## Change the code

1. For anything larger than a small fix, open an issue first, so nobody does work that does not fit.
2. [Run it on your computer](docs/RUN-LOCALLY.md).
3. Read the [architecture](docs/ARCHITECTURE.md). The main rule: a module uses only the public parts of the modules it needs.
4. Keep the change to one thing, and add a test that fails without it.
5. Run the tests:

```powershell
node dev.mjs test
```

```powershell
node dev.mjs e2e
```

6. Open a pull request that says what changes for the people who use the app.

What you send in is shared under the same [MIT licence](LICENSE) as the rest.
