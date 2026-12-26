# Why it is built this way

Read [the architecture](../ARCHITECTURE.md) for how the parts fit. These are the choices people ask about.

**One app, not many services.** An order that takes stock and writes in the books must succeed or fail as a whole. In one app with one database that is one transaction. The modules still have hard borders, checked by a test.

**The database keeps companies apart.** Every query could have a "where company is" that somebody forgets. PostgreSQL's row rules cannot be forgotten, and the app signs in as a user that cannot switch them off.

**Records are described, not programmed.** One description gives a list, form, API, import, export, history and permissions. That is why a new kind of record is one file and one table. Screens with a purpose of their own, such as a price panel, are still ordinary Vue.

**SQL, not an object mapper.** Reports, stock and money need exact SQL and locks. jOOQ keeps it safe from injection, and you can paste a query from the code into any database tool.

**Posted papers never change.** An invoice someone received must stay as it was. Mistakes are put right with a credit note or an opposite entry.

**Background work lives in PostgreSQL.** A job is saved in the same transaction as what caused it, so neither is ever lost alone. It also means one less program to run.

**The generator copies, and leaves out.** Your app is ordinary code in one folder. Modules you did not choose are not there at all, instead of being hidden.

**Dates and rates are data.** Tax rates have a start and end date, so an old invoice keeps its old rate, and next year's rate can be typed in today.
