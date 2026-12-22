/**
 * Cosmetic cape for the player model.
 *
 * The cape is built here instead of reusing the mesh in the Minecraft GLTF. That
 * mesh is a 10x16 plate whose UVs cover a 32 pixel tall slice of a skin atlas,
 * while every cape texture we ship is a 64x32 image that only paints the 16
 * pixel tall cape. The model therefore sampled the wrong half of the artwork and
 * left its 1 pixel side faces fully transparent, which is what made the cape look
 * sliced when seen from the side.
 *
 * Blockium's launcher viewer builds its cape the same way we do here: a closed
 * 10x16x1 box unwrapped with Minecraft's box UV layout, hinged at the shoulders
 * and swung back with a slow wave. A closed box keeps the edge of the cape solid
 * from every angle.
 */
import * as THREE from 'three'

/** Minecraft pixels -> model units. One pixel is 1/16 of a block. */
const PIXEL = 1 / 16

const CAPE_WIDTH = 10
const CAPE_HEIGHT = 16
const CAPE_DEPTH = 1

/** Legacy cape artwork sits at the top left of a 64x32 texture. */
const ATLAS_WIDTH = 64
const ATLAS_HEIGHT = 32

type CapeFace = { x: number; y: number; width: number; height: number }

/**
 * Unwrapped faces of the cape box. Three.js orders box faces as +x, -x, +y, -y,
 * +z, -z; Minecraft puts the side strips first, then top and bottom, then the
 * front and back panels.
 */
const CAPE_FACES: CapeFace[] = [
	{ x: 0, y: CAPE_DEPTH, width: CAPE_DEPTH, height: CAPE_HEIGHT },
	{ x: CAPE_DEPTH + CAPE_WIDTH, y: CAPE_DEPTH, width: CAPE_DEPTH, height: CAPE_HEIGHT },
	{ x: CAPE_DEPTH, y: 0, width: CAPE_WIDTH, height: CAPE_DEPTH },
	{ x: CAPE_DEPTH + CAPE_WIDTH, y: 0, width: CAPE_WIDTH, height: CAPE_DEPTH },
	{ x: CAPE_DEPTH, y: CAPE_DEPTH, width: CAPE_WIDTH, height: CAPE_HEIGHT },
	{
		x: CAPE_DEPTH * 2 + CAPE_WIDTH,
		y: CAPE_DEPTH,
		width: CAPE_WIDTH,
		height: CAPE_HEIGHT,
	},
]

function mapCapeUvs(geometry: THREE.BufferGeometry) {
	const uv = geometry.attributes.uv as THREE.BufferAttribute

	CAPE_FACES.forEach((face, index) => {
		const base = index * 4
		const left = face.x / ATLAS_WIDTH
		const right = (face.x + face.width) / ATLAS_WIDTH
		const top = face.y / ATLAS_HEIGHT
		const bottom = (face.y + face.height) / ATLAS_HEIGHT

		uv.setXY(base + 0, left, top)
		uv.setXY(base + 1, right, top)
		uv.setXY(base + 2, left, bottom)
		uv.setXY(base + 3, right, bottom)
	})

	uv.needsUpdate = true
}

/** Hangs the cape from the shoulder line and just behind the back of the torso. */
export function placeCapeOnTorso(cape: THREE.Object3D, torso: THREE.Box3) {
	cape.position.set(
		(torso.min.x + torso.max.x) / 2,
		torso.max.y - 0.02,
		torso.max.z + 0.015,
	)
}

export type CapeAttachment = {
	group: THREE.Group
	/** Swaps the cape art; `null` takes the cape off. */
	setTexture: (texture: THREE.Texture | null) => void
	/** `1` is the designed swing; larger values flap faster. */
	setWave: (wave: number) => void
	update: (delta: number) => void
	dispose: () => void
}

export function createCapeAttachment(): CapeAttachment {
	const group = new THREE.Group()
	group.name = 'cosmetic_cape'
	group.visible = false

	const geometry = new THREE.BoxGeometry(
		CAPE_WIDTH * PIXEL,
		CAPE_HEIGHT * PIXEL,
		CAPE_DEPTH * PIXEL,
	)
	mapCapeUvs(geometry)

	const material = new THREE.MeshStandardMaterial({
		alphaTest: 0.1,
		flatShading: true,
		metalness: 0,
		roughness: 1,
		side: THREE.DoubleSide,
		toneMapped: false,
		transparent: false,
	})

	const mesh = new THREE.Mesh(geometry, material)
	mesh.name = 'cape'
	mesh.position.y = (-CAPE_HEIGHT * PIXEL) / 2
	mesh.renderOrder = 1
	group.add(mesh)

	let wave = 1
	let elapsed = 0

	group.rotation.order = 'YXZ'

	function setTexture(texture: THREE.Texture | null) {
		material.map = texture
		material.needsUpdate = true
		group.visible = texture !== null
	}

	function setWave(next: number) {
		wave = Math.max(0.1, next)
	}

	function update(delta: number) {
		elapsed += delta

		const swing = (Math.sin(elapsed * 2.6) * 5 + Math.sin(elapsed * 4.3) * 2.5) * wave
		group.rotation.x = THREE.MathUtils.degToRad(-(6 + swing))
		group.rotation.z = THREE.MathUtils.degToRad(Math.sin(elapsed * 1.7) * 1.5 * wave)
	}

	function dispose() {
		geometry.dispose()
		material.dispose()
	}

	return { group, setTexture, setWave, update, dispose }
}
