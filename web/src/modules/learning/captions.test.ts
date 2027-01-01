import { expect, test } from 'vitest'
import { clock, readCaptions } from './captions'

test('both kinds of files are read, without styles and notes', () => {
  expect(readCaptions('\uFEFFWEBVTT - Fire\r\n\r\nNOTE not\r\nfor people\r\n\r\nSTYLE\n::cue {}\n\nintro\n00:01.500 --> 00:03.000 align:start\n<v Ann>Warn &amp; <b>go</b>\nout\n\n01:00:02.000 --> 01:00:04.250\nLater'))
    .toEqual([{ at: 1.5, to: 3, text: 'Warn & go\nout' }, { at: 3602, to: 3604.25, text: 'Later' }])
  expect(readCaptions('1\n00:00:01,000 --> 00:00:02,000\n{\\an8}Hello\n\n2\n00:00:03,000 --> 00:00:02,000\nWrong way')).toEqual([{ at: 1, to: 2, text: 'Hello' }])
  expect(readCaptions('WEBVTT\n\n00:60.000 --> 01:02.000\nNo such time\n\n01:03.000 --> 01:04.000\nFine')).toEqual([{ at: 63, to: 64, text: 'Fine' }])
  expect(() => readCaptions('Just some words')).toThrow('no captions')
})

test('times are short', () => {
  expect([clock(5.9), clock(75), clock(3661)]).toEqual(['0:05', '1:15', '1:01:01'])
})
