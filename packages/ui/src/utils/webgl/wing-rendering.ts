/**
 * Cosmetic wings for the player model.
 *
 * The wings are ported from Blockium's player model: three hinged plates, folded
 * flat against the back when closed and beating while open. The reference builds
 * them as Minecraft model parts, so every plate is a box placed by its centre and
 * every hinge is the distance it sits along the wing. This renderer keeps that
 * authoring and only changes the frame.
 *
 * The reference viewer draws a player that faces `+z` with `y` running down the
 * page. This rig faces `-z` with `y` up, so every position is negated. That
 * mapping is a point reflection, which leaves rotations untouched: the reference
 * angles are used as they are, except that the wing the reference produces with
 * a mirrored parent has its roll and yaw negated instead.
 *
 * The box list, the atlas coordinates and the pose curve all live in
 * `wing-atlas.ts`, which keeps the geometry and the artwork in step.
 */
import * as THREE from 'three'

import {
	WING_ATLAS_SIZE,
	WING_BACK_OFFSET,
	WING_HINGE_SPREAD,
	WING_SCALE,
	WING_SEGMENTS,
	WING_SHOULDER_DROP,
	type WingPart,
	wingPose,
} from './wing-atlas'

/** Minecraft pixels -> model units. The player model is 16 px wide, i.e. 1 unit. */
const PIXEL = 1 / 16

/**
 * Maps the six faces of a box to their slice of the atlas.
 *
 * A Minecraft box unwraps as a strip of four side faces across the top of a row,
 * with the top and bottom panels inside the strip and the front and back panels
 * below it. `wing-atlas.ts` lists the regions in the reference's own order, and
 * this rig's faces are the reference's negated, so `+x` here shows what the
 * reference draws on `-x` and the two broad faces are swapped the same way.
 *
 * Three.js builds box faces in the order `+x, -x, +y, -y, +z, -z` with four
 * vertices each — left-top, right-top, left-bottom, right-bottom. The atlas is
 * loaded with `flipY = false`, so `v` runs down from the top of the image and
 * needs no conversion.
 *
 * `mirrorU` reverses each face horizontally, which is what the reference's
 * negative x scale does to the wing it builds from the same atlas.
 */
function mapBoxUvs(geometry: THREE.BufferGeometry, part: WingPart, mirrorU: boolean) {
	const uv = geometry.attributes.uv as THREE.BufferAttribute
	const { u, v, width, height, depth } = part

	const faces: [number, number, number, number][] = [
		[u, v + depth, depth, height],
		[u + depth + width, v + depth, depth, height],
		[u + depth + width, v, width, depth],
		[u + depth, v, width, depth],
		[u + 2 * depth + width, v + depth, width, height],
		[u + depth, v + depth, width, height],
	]

	faces.forEach(([faceU, faceV, faceWidth, faceHeight], face) => {
		const base = face * 4
		const start = faceU / WING_ATLAS_SIZE
		const end = (faceU + faceWidth) / WING_ATLAS_SIZE
		const left = mirrorU ? end : start
		const right = mirrorU ? start : end
		const top = faceV / WING_ATLAS_SIZE
		const bottom = (faceV + faceHeight) / WING_ATLAS_SIZE

		uv.setXY(base + 0, left, top)
		uv.setXY(base + 1, right, top)
		uv.setXY(base + 2, left, bottom)
		uv.setXY(base + 3, right, bottom)
	})

	uv.needsUpdate = true
}

/**
 * Builds one plate.
 *
 * The reference authors a plate by the centre of its box and thins the wide ones
 * in depth, so the box keeps its authored centre and only its thickness changes.
 * `mirror` is the sign the plate's position takes on the wing pair.
 */
function createPart(part: WingPart, material: THREE.MeshStandardMaterial, mirror: 1 | -1) {
	const { width, height, centre } = part
	const depth = Math.max(part.depth * part.depthScale, 0.02)

	const geometry = new THREE.BoxGeometry(width * PIXEL, height * PIXEL, depth * PIXEL)
	mapBoxUvs(geometry, part, mirror < 0)

	const mesh = new THREE.Mesh(geometry, material)
	mesh.name = 'wing'
	mesh.position.set(-centre[0] * mirror * PIXEL, -centre[1] * PIXEL, -centre[2] * PIXEL)

	return mesh
}

type Wing = { root: THREE.Group; segments: THREE.Group[]; side: -1 | 1 }

const Y_AXIS = new THREE.Vector3(0, 1, 0)
const Z_AXIS = new THREE.Vector3(0, 0, 1)

/**
 * Builds one wing from the authored right-hand list.
 *
 * The reference builds the right wing with its plates running towards `-x` and
 * gets the left one from a mirrored parent. Here the mirror is applied to the
 * hinge chain itself: every pivot and every plate centre takes the other sign on
 * `x`, and the pose angles are negated, which is exactly what that parent scale
 * does to a rotation.
 */
function createWing(side: -1 | 1, material: THREE.MeshStandardMaterial): Wing {
	const mirror: 1 | -1 = side > 0 ? -1 : 1

	const root = new THREE.Group()
	root.name = side > 0 ? 'wing_left' : 'wing_right'
	root.scale.setScalar(WING_SCALE)
	root.position.x = -side * WING_HINGE_SPREAD * PIXEL

	const segments: THREE.Group[] = []
	let parent: THREE.Object3D = root

	for (const segment of WING_SEGMENTS) {
		const group = new THREE.Group()
		group.position.x = -segment.pivot[0] * mirror * PIXEL

		for (const part of segment.parts) {
			group.add(createPart(part, material, mirror))
		}

		parent.add(group)
		segments.push(group)
		parent = group
	}

	return { root, segments, side }
}

/**
 * Each plate is hinged at the tip of the previous one, so the pose angles are
 * relative to the plate before it and compound down the chain. That is what makes
 * the wing fold flat when closed and spread as one sheet when open.
 *
 * The reference writes `roll` about the view axis and `yaw` about the vertical,
 * in that order, and the mirrored wing takes both angles negated.
 */
function animateWing(wing: Wing, open: number, time: number, speed: number) {
	const poses = wingPose(open, time, speed)
	const mirror = wing.side > 0 ? -1 : 1

	wing.segments.forEach((segment, index) => {
		const pose = poses[index]
		if (!pose) return

		const [roll, yaw] = pose
		const rollTurn = new THREE.Quaternion().setFromAxisAngle(
			Z_AXIS,
			THREE.MathUtils.degToRad(mirror * roll),
		)
		const yawTurn = new THREE.Quaternion().setFromAxisAngle(
			Y_AXIS,
			THREE.MathUtils.degToRad(-mirror * yaw),
		)

		segment.quaternion.copy(rollTurn).multiply(yawTurn)
	})
}

/**
 * Places the wing pair on the torso.
 *
 * The hinge hangs 1.5 px below the shoulder line and 2.6 px behind the body
 * centre, which is just past the 2 px back face, so the plates start on the
 * player's back rather than behind it. The torso measures both here, so the
 * hinges follow the model instead of a fixed offset.
 */
export function placeWingsOnTorso(wings: THREE.Object3D, torso: THREE.Box3) {
	wings.position.set(
		(torso.min.x + torso.max.x) / 2,
		torso.max.y - WING_SHOULDER_DROP * PIXEL,
		(torso.min.z + torso.max.z) / 2 + WING_BACK_OFFSET * PIXEL,
	)
}

export type WingAttachment = {
	group: THREE.Group
	/** Swaps the wing art; `null` removes the wings. */
	setTexture: (source: HTMLCanvasElement | ImageBitmap | null) => void
	setOpen: (open: boolean) => void
	setSpeed: (speed: number) => void
	update: (delta: number) => void
	dispose: () => void
}

/**
 * A live pair of wings. Add `group` to the scene once, then call `update` from
 * the render loop with the frame delta in seconds.
 */
export function createWingAttachment(): WingAttachment {
	const group = new THREE.Group()
	group.name = 'cosmetic_wings'
	group.visible = false

	let material: THREE.MeshStandardMaterial | null = null
	let texture: THREE.CanvasTexture | null = null
	let wings: Wing[] = []
	let openAmount = 1
	let targetOpen = 1
	let speed = 1
	let elapsed = 0

	function clear() {
		for (const wing of wings) {
			wing.root.traverse((object) => {
				const mesh = object as THREE.Mesh
				if (mesh.isMesh) mesh.geometry.dispose()
			})
		}
		group.clear()
		wings = []

		material?.dispose()
		material = null
		texture?.dispose()
		texture = null
		group.visible = false
	}

	function setTexture(source: HTMLCanvasElement | ImageBitmap | null) {
		clear()
		if (!source) return

		const canvas = document.createElement('canvas')
		canvas.width = source.width
		canvas.height = source.height
		const context = canvas.getContext('2d')
		if (!context) return
		context.imageSmoothingEnabled = false
		context.drawImage(source, 0, 0)

		texture = new THREE.CanvasTexture(canvas)
		texture.colorSpace = THREE.SRGBColorSpace
		// The atlas is authored with row 0 at the top, like the skin, so the rows are
		// sampled downwards and no vertical flip is applied.
		texture.flipY = false
		// The artwork is pixel art and the in-game renderer samples it with nearest
		// filtering, so the preview does the same. The atlas ships at 2x the authored
		// resolution, which keeps it sharp next to the skin at this size.
		texture.magFilter = THREE.NearestFilter
		texture.minFilter = THREE.NearestMipmapLinearFilter
		texture.needsUpdate = true

		// Alpha-tested cutout, not blended transparency: the plates overlap in
		// depth, and a blended material would not write depth, so plates behind
		// would show through the ones in front and the wing would look shredded.
		material = new THREE.MeshStandardMaterial({
			map: texture,
			transparent: false,
			alphaTest: 0.5,
			side: THREE.DoubleSide,
			flatShading: true,
			toneMapped: false,
			metalness: 0,
			roughness: 1,
		})

		wings = [createWing(-1, material), createWing(1, material)]
		group.add(...wings.map((wing) => wing.root))
		group.visible = true
	}

	function setOpen(open: boolean) {
		targetOpen = open ? 1 : 0
	}

	function setSpeed(next: number) {
		speed = Math.max(0.1, next)
	}

	function update(delta: number) {
		elapsed += delta
		openAmount += (targetOpen - openAmount) * Math.min(1, delta * 6)

		for (const wing of wings) {
			animateWing(wing, openAmount, elapsed, speed)
		}
	}

	return {
		group,
		setTexture,
		setOpen,
		setSpeed,
		update,
		dispose: clear,
	}
}
