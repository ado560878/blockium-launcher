import * as THREE from 'three'

/**
 * Character poses the bundled player model does not ship a clip for.
 *
 * The model only contains idle and interact clips, so a crouch ("Eğilme") and a
 * lift ("Lift") are built on its own bones instead of being faked by reusing an
 * existing clip. Each pose is authored in bone-local space: the character faces
 * local -Z and the cape hangs on +Z, so a positive X rotation swings a limb
 * towards +Z (backwards) and a negative one swings it towards -Z (forwards).
 */

export const SNEAK_ANIMATION_NAME = 'sneak'
export const LIFT_ANIMATION_NAME = 'lift'

const POSE_DURATION_SECONDS = 2.4

type BonePose = {
	/** Rotation in bone-local radians, applied on top of the bone's rest pose. */
	rotation?: [number, number, number]
	/** Offset from the bone's rest position, in model units (1 = one block). */
	position?: [number, number, number]
}

type PoseFrame = {
	time: number
	bones: Record<string, BonePose>
}

const SNEAK_FRAMES: PoseFrame[] = [
	{
		time: 0,
		bones: {
			Body: { rotation: [-0.55, 0, 0], position: [0, -0.08, 0] },
			Head: { rotation: [0.4, 0, 0] },
			Right_Arm: { rotation: [0.6, 0, 0.14] },
			Left_Arm: { rotation: [0.6, 0, -0.14] },
			Right_Leg: { rotation: [-0.26, 0, 0.05] },
			Left_Leg: { rotation: [-0.26, 0, -0.05] },
			Cape: { rotation: [-0.18, 0, 0] },
		},
	},
	{
		time: POSE_DURATION_SECONDS / 2,
		bones: {
			Body: { rotation: [-0.5, 0, 0], position: [0, -0.05, 0] },
			Head: { rotation: [0.36, 0, 0.03] },
			Right_Arm: { rotation: [0.54, 0, 0.14] },
			Left_Arm: { rotation: [0.54, 0, -0.14] },
			Right_Leg: { rotation: [-0.24, 0, 0.05] },
			Left_Leg: { rotation: [-0.24, 0, -0.05] },
			Cape: { rotation: [-0.14, 0, 0] },
		},
	},
	{
		time: POSE_DURATION_SECONDS,
		bones: {
			Body: { rotation: [-0.55, 0, 0], position: [0, -0.08, 0] },
			Head: { rotation: [0.4, 0, 0] },
			Right_Arm: { rotation: [0.6, 0, 0.14] },
			Left_Arm: { rotation: [0.6, 0, -0.14] },
			Right_Leg: { rotation: [-0.26, 0, 0.05] },
			Left_Leg: { rotation: [-0.26, 0, -0.05] },
			Cape: { rotation: [-0.18, 0, 0] },
		},
	},
]

const LIFT_FRAMES: PoseFrame[] = [
	{
		time: 0,
		bones: {
			Body: { rotation: [-0.06, 0, 0], position: [0, 0.32, 0] },
			Head: { rotation: [0.2, 0, 0] },
			Right_Arm: { rotation: [2.5, 0, 0.24] },
			Left_Arm: { rotation: [2.5, 0, -0.24] },
			Right_Leg: { rotation: [0.24, 0, 0.08] },
			Left_Leg: { rotation: [0.18, 0, -0.08] },
			Cape: { rotation: [-0.3, 0, 0] },
		},
	},
	{
		time: POSE_DURATION_SECONDS / 2,
		bones: {
			Body: { rotation: [-0.02, 0, 0], position: [0, 0.4, 0] },
			Head: { rotation: [0.26, 0, 0] },
			Right_Arm: { rotation: [2.58, 0, 0.3] },
			Left_Arm: { rotation: [2.58, 0, -0.3] },
			Right_Leg: { rotation: [0.3, 0, 0.1] },
			Left_Leg: { rotation: [0.12, 0, -0.1] },
			Cape: { rotation: [-0.42, 0, 0] },
		},
	},
	{
		time: POSE_DURATION_SECONDS,
		bones: {
			Body: { rotation: [-0.06, 0, 0], position: [0, 0.32, 0] },
			Head: { rotation: [0.2, 0, 0] },
			Right_Arm: { rotation: [2.5, 0, 0.24] },
			Left_Arm: { rotation: [2.5, 0, -0.24] },
			Right_Leg: { rotation: [0.24, 0, 0.08] },
			Left_Leg: { rotation: [0.18, 0, -0.08] },
			Cape: { rotation: [-0.3, 0, 0] },
		},
	},
]

function buildClip(root: THREE.Object3D, name: string, frames: PoseFrame[]) {
	const boneNames = new Set<string>()
	for (const frame of frames) {
		for (const boneName of Object.keys(frame.bones)) {
			boneNames.add(boneName)
		}
	}

	const tracks: THREE.KeyframeTrack[] = []
	const times = frames.map((frame) => frame.time)

	for (const boneName of boneNames) {
		const bone = root.getObjectByName(boneName)
		if (!bone) continue

		const restRotation = bone.quaternion.clone()
		const restPosition = bone.position.clone()

		const rotationValues: number[] = []
		const positionValues: number[] = []
		let animatesPosition = false

		for (const frame of frames) {
			const pose = frame.bones[boneName] ?? {}
			const rotation = pose.rotation ?? [0, 0, 0]

			const bend = new THREE.Quaternion().setFromEuler(
				new THREE.Euler(rotation[0], rotation[1], rotation[2], 'XYZ'),
			)
			const composed = restRotation.clone().multiply(bend)
			rotationValues.push(composed.x, composed.y, composed.z, composed.w)

			const offset = pose.position ?? [0, 0, 0]
			if (pose.position) animatesPosition = true
			positionValues.push(
				restPosition.x + offset[0],
				restPosition.y + offset[1],
				restPosition.z + offset[2],
			)
		}

		tracks.push(new THREE.QuaternionKeyframeTrack(`${boneName}.quaternion`, times, rotationValues))

		if (animatesPosition) {
			tracks.push(new THREE.VectorKeyframeTrack(`${boneName}.position`, times, positionValues))
		}
	}

	const clip = new THREE.AnimationClip(name, POSE_DURATION_SECONDS, tracks)
	return clip
}

/**
 * Builds the crouch and lift clips for a loaded player model.
 *
 * Returns an empty list when the model has no player bones, so an unexpected
 * model still previews its own clips instead of failing.
 */
export function createProceduralClips(root: THREE.Object3D): THREE.AnimationClip[] {
	if (!root.getObjectByName('Body')) return []

	return [
		buildClip(root, SNEAK_ANIMATION_NAME, SNEAK_FRAMES),
		buildClip(root, LIFT_ANIMATION_NAME, LIFT_FRAMES),
	]
}
