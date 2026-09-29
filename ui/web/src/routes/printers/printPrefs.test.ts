import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'

import { PRINT_ON_SAVE_KEY, readPrintOnSave, usePrintOnSave, writePrintOnSave } from './printPrefs'

afterEach(() => window.localStorage.clear())

describe('printPrefs', () => {
  it('is on until this browser says otherwise', () => {
    expect(readPrintOnSave()).toBeNull()
    const { result } = renderHook(() => usePrintOnSave())
    expect(result.current[0]).toBe(true)
  })

  // Mutation (MW8): `writePrintOnSave` does not write -> the second mount reads on again.
  it('remembers off across mounts', () => {
    const first = renderHook(() => usePrintOnSave())
    act(() => first.result.current[1](false))
    first.unmount()
    expect(window.localStorage.getItem(PRINT_ON_SAVE_KEY)).toBe('off')
    const second = renderHook(() => usePrintOnSave())
    expect(second.result.current[0]).toBe(false)
    writePrintOnSave(true)
    expect(readPrintOnSave()).toBe(true)
  })
})
