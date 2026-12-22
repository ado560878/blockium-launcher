/**
 * Geometry and texture layout for the cosmetic wings.
 *
 * The wings are ported from Blockium's launcher viewer. Its wings are three
 * hinged plates made of Minecraft boxes, and the artwork is a single 64x64 atlas
 * stored at twice that size. Keeping the box list, the UV coordinates and the
 * pivot chain here means the renderer never has to guess where a pixel lands.
 *
 * The numbers below are the reference's own: box unwrap origins, plate sizes and
 * the centre of each plate relative to its hinge. The reference frame is a
 * Minecraft model seen from the front, with `y` running down the wing and `z`
 * towards the viewer; `wing-rendering.ts` converts it to the renderer's frame.
 */

/** One wing is three plates; the last plate is the tip. */
export type WingPart = {
	/** Box unwrap origin in atlas pixels. */
	u: number
	v: number
	/** Box size in Minecraft pixels. */
	width: number
	height: number
	depth: number
	/**
	 * Centre of the box relative to the plate's hinge, in Minecraft pixels:
	 * `x` outwards, `y` down the wing, `z` towards the viewer.
	 */
	centre: [number, number, number]
	/**
	 * How much of `depth` the plate is drawn at. The reference thins the wide
	 * plates with a dilation, which leaves their centre where it was authored.
	 */
	depthScale: number
}

export type WingSegment = {
	/** Hinge of this plate, relative to the previous one, in Minecraft pixels. */
	pivot: [number, number, number]
	parts: WingPart[]
}

/**
 * Atlas coordinate space, in pixels. Blockium authors the wings at 64x64 and
 * ships them at 128x128, so a UV is an atlas pixel divided by this value.
 */
export const WING_ATLAS_SIZE = 64

/** Pixel size of the shipped atlas images. */
export const WING_TEXTURE_SIZE = 128

/**
 * The wing plates, authored exactly like the reference model.
 *
 * The reference builds a right wing extending towards `-x` and mirrors it to get
 * the left one, so this list is that right wing.
 */
export const WING_SEGMENTS: WingSegment[] = [
	{
		pivot: [0, 0, 0],
		parts: [
			{ u: 20, v: 0, width: 7, height: 1, depth: 1, centre: [-3.5, 0, 0], depthScale: 1 },
			{ u: 0, v: 0, width: 8, height: 12, depth: 1, centre: [-4, 6.5, 0], depthScale: 0.3 },
			{
				u: 20,
				v: 10,
				width: 7,
				height: 6,
				depth: 1,
				centre: [-3.5, 3.5, -0.45],
				depthScale: 0.3,
			},
		],
	},
	{
		pivot: [-7, 0, 0],
		parts: [
			{ u: 20, v: 3, width: 6, height: 1, depth: 1, centre: [-3, 0, 0], depthScale: 1 },
			{ u: 0, v: 14, width: 7, height: 12, depth: 1, centre: [-3.5, 6.5, 0], depthScale: 0.3 },
			{
				u: 20,
				v: 18,
				width: 6,
				height: 7,
				depth: 1,
				centre: [-3, 4, -0.45],
				depthScale: 0.3,
			},
			{ u: 40, v: 0, width: 1, height: 2, depth: 1, centre: [0, -1.5, 0], depthScale: 1 },
		],
	},
	{
		pivot: [-6, 0, 0],
		parts: [
			{ u: 20, v: 6, width: 6, height: 1, depth: 1, centre: [-3, 0, 0], depthScale: 1 },
			{ u: 0, v: 28, width: 6, height: 11, depth: 1, centre: [-3, 6, 0], depthScale: 0.3 },
		],
	},
]

/** Hinge height below the shoulder line, in Minecraft pixels. */
export const WING_SHOULDER_DROP = 1.5

/**
 * How far behind the torso centre the hinge sits, in Minecraft pixels.
 *
 * The body is 4 px deep, so its back surface is 2 px behind its centre. A hinge
 * at 2.6 px puts the plates' front face on that surface: the wings grow out of
 * the back instead of floating 3 px behind it, while the membrane still clears
 * the torso instead of sinking into it.
 */
export const WING_BACK_OFFSET = 2.6

/** Horizontal distance between the two hinges, in Minecraft pixels. */
export const WING_HINGE_SPREAD = 1.5

/** Overall scale of the pair, matching the reference viewer. */
export const WING_SCALE = 0.9

/** Open amount plus animation phase -> `[roll, yaw]` per plate, in degrees. */
export function wingPose(open: number, time: number, speed: number, extra = 0) {
	const phase = time * 3 * speed * (1 + extra)
	const flap = (x: number) => Math.sin(x + 0.4 * Math.sin(x))
	const lerp = (closed: number, opened: number) => closed + (opened - closed) * open

	return [
		[lerp(-15, 8 + 30 * flap(phase)), lerp(75, 26)],
		[lerp(-6, 22 * flap(phase - 0.55)), lerp(14, 4)],
		[lerp(-4, 16 * flap(phase - 1.1)), lerp(10, 2)],
	] as [number, number][]
}
