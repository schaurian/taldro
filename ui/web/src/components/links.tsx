import { Anchor, Button, Menu, NavLink } from '@mantine/core'
import type {
  AnchorProps,
  ButtonProps,
  ElementProps,
  MenuItemProps,
  NavLinkProps,
} from '@mantine/core'
import { createLink } from '@tanstack/react-router'
import type { Ref } from 'react'

/**
 * Mantine's link-shaped components, wired to the router so `to`, `params` and `search` are typed.
 *
 * `<Anchor component={Link} to="/inv/$inv" params={{ inv }}>` compiles to an anchor that works,
 * and to a `params` of `any`: a polymorphic `component` prop hands the inner component's props
 * through as a bag, and TanStack Router's generics -- which are what turn `to="/inv/$inv"` into
 * "this link must supply an `inv`" -- have nothing to attach to. Under `strict` that is 37 type
 * errors; without them it would have been 37 links nothing checks.
 *
 * `createLink` is the router's own answer: hand it a component that takes anchor props and it
 * returns one with `Link`'s full typed surface. So a link to a route that does not exist, or one
 * that forgets a path parameter, is still a compile error -- which is the property every comment
 * in this codebase about `to` being typed is relying on.
 *
 * `'color'` is omitted from the anchor attributes on the two that have a Mantine `color` of their
 * own: HTML's `color` is a legacy presentational string and Mantine's is a theme key, and the two
 * cannot be the same prop.
 */

type AnchorLinkProps = AnchorProps &
  ElementProps<'a', keyof AnchorProps> & { ref?: Ref<HTMLAnchorElement> }

function MantineAnchor(props: AnchorLinkProps) {
  return <Anchor {...props} />
}

type ButtonLinkProps = ButtonProps &
  ElementProps<'a', keyof ButtonProps> & { ref?: Ref<HTMLAnchorElement> }

function MantineButtonAnchor(props: ButtonLinkProps) {
  return <Button component="a" {...props} />
}

type NavLinkLinkProps = NavLinkProps &
  ElementProps<'a', keyof NavLinkProps> & { ref?: Ref<HTMLAnchorElement> }

/**
 * `aria-current` follows `active`, the caller's section match, and not the router's own: the
 * router calls a link active when the location is under it, so Overview (`/inv/$inv`) would read
 * as the current page on every screen of the inventory -- and Mantine paints `[aria-current]`
 * exactly as it paints `active`, so two entries were highlighted at once.
 */
function MantineNavLinkAnchor({ active, ...props }: NavLinkLinkProps) {
  return (
    <NavLink
      component="a"
      {...props}
      active={active === true}
      aria-current={active === true ? 'page' : undefined}
      data-status={undefined}
    />
  )
}

type MenuItemLinkProps = MenuItemProps &
  ElementProps<'a', keyof MenuItemProps> & { ref?: Ref<HTMLAnchorElement> }

function MantineMenuItemAnchor(props: MenuItemLinkProps) {
  return <Menu.Item component="a" {...props} />
}

/** A text link. */
export const AnchorLink = createLink(MantineAnchor)
/** A link that looks like a button -- a primary action that navigates rather than submits. */
export const ButtonLink = createLink(MantineButtonAnchor)
/** One row of the inventory nav. */
export const NavLinkLink = createLink(MantineNavLinkAnchor)
/**
 * One entry of a `Menu` that navigates. A hand-built `href` is not the same thing: the router writes a search
 * value JSON-quoted when it would otherwise parse back as something else, so `?tag=4006381333931` built by
 * hand arrives as a NUMBER and a validator that wants a string drops it.
 */
export const MenuItemLink = createLink(MantineMenuItemAnchor)
