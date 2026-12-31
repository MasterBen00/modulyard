export default {
  notes: [
    'A button on a record now follows the reach of the right behind it. Someone who may change only their own quotes can no longer finish, send or cancel the quotes of others.',
    'A record says at once whether you may change it, so pages stop offering buttons that would be refused.',
    'An insurer refusing a prescription claim, pharmacy bench findings and the controlled drugs book are saved and shown as they should be.',
    'A form that is sent without its customer names the empty field.',
    'Accountants in the laundry, law office and storage kits can add and change contacts, as in every other kit. This is for new companies; change the role under Settings, Roles in yours.',
    'A test compares what the screens expect with what the server answers. Run "node dev.mjs test".',
    'Every screen was checked in light and dark, on a computer and a phone: text is easier to read, the keyboard shows where you are, and each browser tab says which page it holds.',
    'On a sales or purchase order, the list of what was made from it is now called "Made from this", so it is not mistaken for the files of the record.',
    'Quicker with much data: the morning on Home, stock levels, stock ageing, audiences, gym members who may leave, the months to close and every export of a list. Long reports and rosters show their first rows and a button for more; on paper they are whole.',
    'When the database is away for a moment, or the disk is full, people read just that, and tills and phones send their work again later. Visitors of a website see "Back in a minute".',
    'If the server stops in the middle of a sale at a till, the goods leave the stock two minutes after it is back, and not the next morning.',
    'node dev.mjs restore looks first whether a backup can be read, and changes nothing if it cannot. People can go on until then.',
  ],
  warnings: [
    'Look at your own roles once. If people act on each other\'s quotes, orders or requests, their role needs that right for the team, the branch or everything, and not only for their own records.',
    'If you wrote a RecordType.Action that starts a new record from an old one, such as "Order again", add .asNew() to it so that seeing the old record stays enough.',
    'The update adds indexes to the lines of receipts, deliveries and the books, and to contacts. With millions of rows that takes a minute or two, once.',
    'The address /api/system/status now answers 503 when the files are away or the disk has less than 1 GB left, so a service that watches it can warn you in time.',
  ],
}
